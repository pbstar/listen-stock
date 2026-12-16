"""CNB 凭证仅发给发布仓库的 OpenAPI，公开下载和预签名上传各自独立。"""

import getpass
import hashlib
import http.client
import json
import os
import re
import sys
import time
from pathlib import Path
from urllib.parse import urljoin, urlsplit, urlunsplit


APK_LIMIT = 64 * 1024 * 1024
JSON_LIMIT = 64 * 1024
HOSTS = {"cnb.cool", "api.cnb.cool"}
HOST = r"[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+"
VERSION = r"[0-9]+(?:\.[0-9]+)+"


class ReleaseError(Exception):
    pass


def require(condition, message):
    if not condition:
        raise ReleaseError(message)


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def address(url):
    parsed = urlsplit(url)
    require(parsed.scheme == "https" and parsed.hostname == parsed.netloc.lower()
            and re.fullmatch(HOST, parsed.hostname) and "#" not in url,
            "只允许不含凭据、端口和片段的 HTTPS 地址")
    return parsed


def request(method, url, limit, body=None, headers=None):
    parts = address(url)
    path = urlunsplit(("", "", parts.path, parts.query, ""))
    connection = http.client.HTTPSConnection(parts.hostname, timeout=30)
    try:
        connection.request(method, path, body, headers or {})
        with connection.getresponse() as response:
            if response.status in (301, 302, 303, 307, 308):
                redirect = response.getheader("Location")
                require(method == "GET" and not headers and redirect, "拒绝带凭据或写操作的重定向")
                return None, urljoin(url, redirect)
            require(200 <= response.status < 300, f"{method} {parts.hostname} 返回 HTTP {response.status}")
            if method == "GET":
                require(response.status == 200 and "html" not in response.getheader("Content-Type", "").lower(),
                        "下载链接返回了网页或不完整文件，请检查仓库公开权限")
            data = response.read(limit + 1)
            require(len(data) <= limit, "响应超过大小上限")
            return data, None
    finally:
        connection.close()


class Cnb:
    def __init__(self):
        defaults = Path("cnb.properties").read_text(encoding="utf-8").splitlines()
        config = dict(line.split("=", 1) for line in defaults if line.startswith(("CNB_REPO=", "CNB_HOSTS=")))
        self.token = os.environ.pop("CNB_TOKEN", "")
        self.repo = os.environ.get("CNB_REPO", config["CNB_REPO"])
        self.hosts = os.environ.get("CNB_HOSTS", config["CNB_HOSTS"]).lower()
        require(re.fullmatch(r"[A-Za-z0-9_-][A-Za-z0-9_.-]*(/[A-Za-z0-9_-][A-Za-z0-9_.-]*)+", self.repo)
                and not self.repo.endswith(".git"), "请设置 CNB_REPO=组织/仓库，不带 .git")
        extra = set(self.hosts.split(",")) if self.hosts else set()
        require(all(re.fullmatch(HOST, host) for host in extra), "CNB_HOSTS 仅接受以英文逗号分隔的完整域名")
        self.allowed = HOSTS | extra
        self.home = f"https://cnb.cool/{self.repo}"
        self.api = f"https://api.cnb.cool/{self.repo}/-/releases"

    def public(self, url, limit):
        for _ in range(6):
            host = address(url).hostname
            require(host in self.allowed, f"未允许跳转到 {host}，请核实该域名后再配置 CNB_HOSTS")
            data, url = request("GET", url, limit)
            if data is not None:
                return data
        raise ReleaseError("公开下载超过 5 次跳转")

    def raw(self, name):
        limit = JSON_LIMIT if name == "latest.json" else 1024 * 1024
        return self.public(f"{self.home}/-/git/raw/main/{name}", limit)

    def attachment(self, url):
        item = address(url)
        prefix = f"/{self.repo}/-/releases/"
        require(item.hostname in HOSTS and "?" not in url and item.path.startswith(prefix)
                and re.fullmatch(r"[a-zA-Z0-9_./-]+", item.path[len(prefix):])
                and not re.search(r"\.\.|//|/\.(?:/|$)", item.path), "APK 入口必须是本仓库的固定 Release 附件链接")

    def apk(self, url):
        self.attachment(url)
        data = self.public(url, APK_LIMIT)
        require(data.startswith(b"PK\x03\x04"), "下载内容不是 APK，请检查是否要求登录或存在验证码")
        return data

    def auth(self):
        if not self.token and sys.stdin.isatty():
            self.token = getpass.getpass("请输入 CNB 发布令牌（不回显） ").strip()
        require(self.token, "请设置仅授权发布仓库的 CNB_TOKEN")

    def call(self, suffix="", method="GET", payload=None):
        self.auth()
        headers = {"Authorization": "Bearer " + self.token, "Accept": "application/vnd.cnb.api+json"}
        body = None
        if payload is not None:
            body = json.dumps(payload, ensure_ascii=False).encode()
            headers["Content-Type"] = "application/json"
        data, _ = request(method, self.api + suffix, 8 * 1024 * 1024, body, headers)
        return json.loads(data) if data.strip() else None

    def records(self):
        result = {}
        page = 1
        while True:
            items = self.call(f"?page={page}&page_size=50")
            require(isinstance(items, list), "无法读取 CNB 版本列表")
            if not items:
                return result
            for item in items:
                tag = item["tag_name"]
                require(tag not in result, "版本列表在读取期间发生变化，请重试")
                result[tag] = item
            page += 1

    def upload(self, suffix, name, data):
        payload = dict(asset_name=name, size=len(data), ttl=0, overwrite=False)
        ticket = self.call(suffix + "/asset-upload-url", "POST", payload)
        verify = urljoin(self.api + "/", ticket["verify_url"])
        prefix = self.api + suffix + "/asset-upload-confirmation/"
        require(verify.startswith(prefix), "确认地址不属于本仓库当前版本")
        request("PUT", ticket["upload_url"], JSON_LIMIT, data)
        self.call(verify[len(self.api):], "POST")

    def create(self, tag, body, head, prerelease=False):
        return self.call("", "POST", dict(tag_name=tag, target_commitish=head, draft=True, prerelease=prerelease,
                                         make_latest="false", name=f"摸鱼听盘 {tag}", body=body))

    def publish(self, item, filename, data):
        suffix = "/" + item["id"]
        item = self.call(suffix)
        if not item.get("assets"):
            require(item["draft"], "已有公开版本缺少附件，请人工核实")
            self.upload(suffix, filename, data)
            item = self.call(suffix)
        asset = only_asset(item, filename, data)
        if item["draft"]:
            self.call(suffix, "PATCH", {"draft": False})
            item = self.call(suffix)
            require(item["draft"] is False, "Release 仍处于草稿状态")
            asset = only_asset(item, filename, data)
        return asset["browser_download_url"]

    def withdraw(self, item):
        self.call("/" + item["id"], "PATCH", {"draft": True})
        print("已请求将该版本恢复为草稿，请核查附件状态。")


def only_asset(item, name, data):
    assets = item.get("assets") or []
    require(len(assets) == 1 and assets[0]["name"] == name and assets[0]["size"] == len(data),
            "同名版本的附件信息与本地不一致，禁止覆盖")
    require(not assets[0].get("expired_at"), "附件有到期时间，未切换下载入口")
    if assets[0].get("hash_algo", "").lower().replace("-", "") == "sha256":
        require(assets[0]["hash_value"].lower() == sha256(data), "CNB 附件摘要与本地不一致")
    return assets[0]


def check_public(cnb, files):
    for wait in (0, 2, 5):
        time.sleep(wait)
        if all(cnb.raw(name) == data for name, data in files.items()):
            return
    raise ReleaseError("已提交，公开文件可能仍有缓存，请稍后用 --publish-only 复核")

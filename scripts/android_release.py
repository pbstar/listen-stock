"""在本机生成正式安装包，核对应用 ID、版本和签名。"""

import json
import os
import re
import shutil
import subprocess
import tempfile
from pathlib import Path

from cnb import APK_LIMIT, VERSION, require, sha256


OUTPUT = Path.home() / "Downloads/listen-stock-releases"
KEY = Path.home() / ".android/listen-stock-release/listen-stock-release.p12"
APPLICATION_ID = "cn.pbstar.listenstock"
MIN_SDK = 33
# 固定正式签名证书的 SHA-256，不能从待发包动态推断。
CERT = "425c7d90ce5d426d2dfdc880048cf289bec48201c66d4a0f183ba105aad0953d"


def run(*args, capture=False):
    result = subprocess.run(args, check=True, text=True, stdout=subprocess.PIPE if capture else None)
    return result.stdout.strip() if capture else None


def source():
    require(not run("git", "status", "--porcelain", capture=True), "请先提交或整理源码工作区的改动")
    return run("git", "rev-parse", "HEAD", capture=True)


def tools():
    sdk = os.environ.get("ANDROID_HOME")
    require(sdk, "请设置 ANDROID_HOME")
    folder = Path(sdk) / "build-tools/36.0.0"
    for name in ("aapt", "apksigner", "zipalign"):
        require(os.access(folder / name, os.X_OK), f"未找到 Android Build Tools 36.0.0 的 {name}")
    return folder


def highest_local():
    # 保留接入自动发版前已经分配的版本号。
    maximum = 14
    for path in OUTPUT.glob("*/build.json"):
        maximum = max(maximum, json.loads(path.read_bytes())["versionCode"])
    return maximum


def write_record(path, record):
    with path.open("x", encoding="utf-8") as file:
        json.dump(record, file, ensure_ascii=False, indent=2)
        file.write("\n")


def verify(apk, version, code):
    sdk = tools()
    run(sdk / "zipalign", "-c", "-p", "4", apk)
    output = run(sdk / "apksigner", "verify", "--print-certs", apk, capture=True)
    digests = re.findall(r"^Signer #\d+ certificate SHA-256 digest:\s*([0-9a-fA-F]+)$", output, re.M)
    require([s.lower() for s in digests] == [CERT], "APK 签名与正式签名证书不匹配")
    info = run(sdk / "aapt", "dump", "badging", apk, capture=True)
    package = re.search(r"^package: (.+)$", info, re.M)
    sdk_level = re.search(r"^sdkVersion:'(\d+)'", info, re.M)
    require(package and sdk_level, "无法读取 APK 元数据")
    fields = dict(re.findall(r"(\w+)='([^']*)'", package[1]))
    require(fields.get("name") == APPLICATION_ID, f"APK 包名不符，预期为 {APPLICATION_ID}")
    require(fields.get("versionCode") == str(code) and fields.get("versionName") == version
            and int(sdk_level[1]) == MIN_SDK, "版本或最低系统要求不符")
    require(0 < apk.stat().st_size <= APK_LIMIT, "APK 须大于 0 且不超过 64 MiB")
    return apk.read_bytes()


def sign(apk, cnb, version, code):
    sdk = tools()
    require(KEY.is_file(), f"未找到正式签名文件 {KEY}")
    run("./gradlew", ":app:assembleRelease", ":app:lintRelease",
        f"-PreleaseName={version}", f"-PreleaseCode={code}",
        f"-PcnbRepo={cnb.repo}", f"-PcnbHosts={cnb.hosts}")
    unsigned = Path("app/build/outputs/apk/release/app-release-unsigned.apk")
    aligned = apk.with_suffix(".aligned")
    run(sdk / "zipalign", "-f", "-p", "4", unsigned, aligned)
    run(sdk / "apksigner", "sign", "--ks", KEY, "--v4-signing-enabled", "false", "--out", apk, aligned)
    aligned.unlink()


class Build:
    def __init__(self, cnb, version):
        require(len(version) <= 64 and re.fullmatch(VERSION, version), "版本名须为点分数字，最长 64 位")
        self.version = version
        self.directory = OUTPUT / version
        self.apk = self.directory / f"listen-stock-{version}.apk"
        self.cnb = cnb
        self.commit = source()
        self.tag = "v" + version

    def metadata(self, data, code):
        return dict(applicationId=APPLICATION_ID, versionCode=code, versionName=self.version, minSdk=MIN_SDK,
                    size=len(data), sha256=sha256(data), repo=self.cnb.repo, hosts=self.cnb.hosts,
                    sourceCommit=self.commit)

    def build(self, code):
        require(not self.directory.exists(), "本地已有该版本，请使用 --publish-only 或提升版本名")
        require(0 < code <= 2100000000, "versionCode 超出可用范围")
        OUTPUT.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=OUTPUT) as directory:
            apk = Path(directory) / "artifacts" / self.apk.name
            apk.parent.mkdir()
            sign(apk, self.cnb, self.version, code)
            data = verify(apk, self.version, code)
            require(source() == self.commit, "构建期间源码发生变化")
            self.meta = self.metadata(data, code)
            write_record(apk.parent / "build.json", self.meta)
            # 校验通过才把成品和记录一起移出临时目录，未完成的构建不会占用正式文件名。
            apk.parent.rename(self.directory)
        self.data = data
        print(f"已验签 {self.apk}（versionCode {code}）\nSHA-256 {self.meta['sha256']}")

    def load(self):
        record = self.directory / "build.json"
        require(self.apk.is_file() and record.is_file(), "未找到该版本的签名产物和构建记录")
        self.meta = json.loads(record.read_bytes())
        code = self.meta["versionCode"]
        require(type(code) is int and 0 < code <= 2100000000, "本地版本号错误")
        self.data = verify(self.apk, self.version, code)
        require(self.meta == self.metadata(self.data, code), "成品、源码提交或分发配置与构建记录不一致")


def write_qr(url, path, scale=10):
    if shutil.which("qrencode"):
        run("qrencode", "-s", str(scale), "-o", path, url)
    elif shutil.which("xcrun"):
        run("xcrun", "swift", "scripts/qrcode.swift", url, path, str(scale))
    else:
        raise FileNotFoundError("请安装 qrencode 或 macOS Xcode 命令行工具")


def qr_code(cnb):
    path = OUTPUT / f"{cnb.repo.replace('/', '-')}.png"
    try:
        OUTPUT.mkdir(parents=True, exist_ok=True)
        write_qr(cnb.home, path)
        return path
    except (OSError, subprocess.CalledProcessError):
        return "生成失败，可直接分享首页链接"


def download_qr(url):
    with tempfile.TemporaryDirectory() as folder:
        path = Path(folder) / "download.png"
        write_qr(url, path, scale=6)
        return path.read_bytes()


def verify_qr(data, url):
    require(data.startswith(b"\x89PNG\r\n\x1a\n"), "下载二维码不是 PNG 图片")
    with tempfile.TemporaryDirectory() as folder:
        path = Path(folder) / "download.png"
        path.write_bytes(data)
        if shutil.which("xcrun"):
            decoded = run("xcrun", "swift", "scripts/qrcode.swift", "--read", path, capture=True)
        elif shutil.which("zbarimg"):
            decoded = run("zbarimg", "--quiet", "--raw", path, capture=True)
        else:
            # 仅安装 qrencode 时可精确比对同一生成器的产物，禁止跳过检查。
            require(data == download_qr(url), "二维码与本地生成结果不同，请安装 zbarimg 复核")
            return
        require(decoded == url, "下载二维码未指向当前版本 APK")

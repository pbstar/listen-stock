"""首次准备分发仓库与下载探测，日常构建不执行这些操作。"""

import tempfile

from android_release import Build
from cnb import require, sha256
from distribution import Distribution


PROBE_VERSION = "0.0"


def inspect_probe(cnb, url):
    cnb.raw("README.md")
    data = cnb.apk(url)
    print(f"匿名读取成功，APK {len(data)} 字节\nSHA-256 {sha256(data)}")


def initialize(cnb, publish_probe):
    probe = Build(cnb, PROBE_VERSION) if publish_probe else None
    with tempfile.TemporaryDirectory() as folder:
        dist = Distribution(cnb, folder, initialize=True)
        print(f"发布仓库就绪 {cnb.home}")
        if probe is None:
            return
        require(not dist.highest, "已有正式发布记录，请使用 --latest 复核")
        # 重试时复用同一份已验签的 APK，避免重新签名导致远端摘要不一致。
        if probe.directory.exists():
            probe.load()
        else:
            probe.build(1)
        data = probe.data
        tag = "probe"
        body = f"仅用于验证安装包下载，请勿安装。\n\nsha256: {sha256(data)}"
        item = cnb.records().get(tag)
        require(not item or item["body"].strip() == body, "已有其他测试附件，请使用 --probe 检查")
        item = item or cnb.create(tag, body, dist.head, prerelease=True)
        url = cnb.publish(item, "listen-stock-probe.apk", data)
        cnb.attachment(url)
        print(f"已公开探测包。复查命令 ./release.sh --probe '{url}'")
        print(f"本地 SHA-256 {sha256(data)}")
        require(cnb.apk(url) == data, "测试包与本地文件不一致")
        cnb.raw("README.md")
        print("首页和探测包均可匿名读取，远端 APK 与本地完全一致。")

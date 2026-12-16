"""摸鱼听盘本地构建与 CNB 发布入口。"""

import argparse
import json
import re
import subprocess
import sys
import tempfile
from datetime import datetime, timedelta, timezone
from http.client import HTTPException
from pathlib import Path

from android_release import Build, download_qr, highest_local, qr_code, write_record
from cnb import Cnb, JSON_LIMIT, VERSION, ReleaseError, check_public, require, sha256
from distribution import Distribution, pages, qr_name


PROBE_VERSION = "0.0"


def arguments():
    parser = argparse.ArgumentParser(prog="./release.sh", description=__doc__)
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--build-only", action="store_true", help="仅构建签名 APK，不修改发布仓库")
    modes.add_argument("--publish-only", action="store_true", help="复用已验收的本地 APK")
    modes.add_argument("--latest", action="store_true", help="匿名核查当前版本、下载入口和 APK")
    modes.add_argument("--init", action="store_true", help="仅在空仓库初始化 main 和 README")
    parser.add_argument("--publish-probe", action="store_true", help="配合 --init 构建并公开上传签名探测包")
    modes.add_argument("--probe", metavar="URL", help="匿名验证测试包的固定下载地址与跳转域名")
    parser.add_argument("version", nargs="?", help="版本号，如 0.15")
    parser.add_argument("notes", nargs="?", help="更新说明，可换行分项")
    args = parser.parse_intermixed_args()
    require(args.init or not args.publish_probe, "--publish-probe 只可随 --init 一起使用")
    if args.init or args.latest or args.probe is not None:
        require(not args.version, "初始化、查询和探测不接受版本参数")
    elif args.build_only:
        require(args.version and not args.notes, "用法 ./release.sh 0.15 --build-only")
    else:
        require(args.version and args.notes and args.notes.strip(), "请提供版本名和更新说明，详见 --help")
    require(args.version != PROBE_VERSION, f"{PROBE_VERSION} 仅用于下载探测")
    return args


def highest_remote(records, skip=None):
    maximum = 0
    for tag, item in records.items():
        if tag == skip or not re.fullmatch("v" + VERSION, tag):
            continue
        match = re.search(r"^versionCode: (\d+)\s*$", item["body"], re.M)
        require(match, "存在缺少 versionCode 的正式 Release，请先核实并补全记录")
        maximum = max(maximum, int(match[1]))
    return maximum


def plan_release(build, notes, dist, existing):
    plan = build.directory / "publish.json"
    lines = [line.strip() for line in notes.splitlines() if line.strip()]
    require(len(notes.encode()) <= 8192 and len(lines) <= 100, "更新说明最多 100 条、8 KiB")
    if not plan.exists():
        require(not existing, "远端已有同名版本，缺少本地发布记录，禁止复用")
        day = datetime.now(timezone(timedelta(hours=8))).date().isoformat()
        write_record(plan, dict(base=dist.head, publishedAt=day, releaseNotes=lines))
    record = json.loads(plan.read_bytes())
    require(record["releaseNotes"] == lines, "重试时请沿用最初的更新说明")
    return record


def description(build, plan):
    lines = ["- " + line for line in plan["releaseNotes"]]
    fields = ["versionCode", "sourceCommit", "sha256"]
    return "\n".join(lines + [""] + [f"{key}: {build.meta[key]}" for key in fields])


def manifest(build, plan, url):
    result = {key: build.meta[key] for key in ("versionCode", "versionName", "size", "sha256", "minSdk")}
    return dict(result, apkUrl=url, publishedAt=plan["publishedAt"], releaseNotes=plan["releaseNotes"])


def verify_remote(build, url):
    data = build.cnb.apk(url)
    require(len(data) == build.meta["size"] and sha256(data) == build.meta["sha256"],
            "匿名下载的 APK 和本地文件不一致")


def resume(build, item, plan, body):
    release_id = plan.get("releaseId")
    if release_id:
        item = build.cnb.call("/" + release_id)
    if item:
        require(item["tag_name"] == build.tag and item["body"].strip() == body,
                "同名版本的源码、摘要或说明不一致，禁止覆盖")
    else:
        item = build.cnb.create(build.tag, body, plan["base"])
    if not release_id:
        # 保存草稿 ID。即使列表不展示草稿，断点重试也能直接查询这一版。
        with tempfile.TemporaryDirectory(dir=build.directory) as directory:
            path = Path(directory) / "publish.json"
            write_record(path, dict(plan, releaseId=item["id"]))
            path.replace(build.directory / "publish.json")
    return item


def prepare(build, item, dist, plan):
    cnb = build.cnb
    try:
        url = cnb.publish(item, build.apk.name, build.data)
        verify_remote(build, url)
        current = manifest(build, plan, url)
        files = pages(current)
        files[qr_name(current)] = download_qr(url)
        require(len(files["latest.json"]) <= JSON_LIMIT, "清单过大")
        records = cnb.records()
        require(highest_remote(records, build.tag) < build.meta["versionCode"], "存在版本号冲突")
        require(records[build.tag]["id"] == item["id"] and not records[build.tag]["draft"],
                "发布记录发生变化，请检查后重试")
        return files
    except Exception:
        print("未切换下载入口，正在检查该版本是否需要恢复为草稿。")
        # 不撤下并发发布者可能已切换到的版本。无法确认时保留记录，由发布者核查。
        if dist.remote_head() == dist.head and not cnb.call("/" + item["id"])["draft"]:
            cnb.withdraw(item)
        raise


def publish(build, notes, dist):
    cnb = build.cnb
    code = build.meta["versionCode"]
    records = cnb.records()
    item = records.get(build.tag)
    plan = plan_release(build, notes, dist, item)
    body = description(build, plan)
    require(not item or item["body"].strip() == body, "同名版本的源码、摘要或说明不一致，禁止覆盖")
    if dist.current and dist.current["versionCode"] == code:
        require(item and not item["draft"], "当前清单与 Release 状态不符")
        url = dist.current["apkUrl"]
        require(dist.current == manifest(build, plan, url), "版本号已被其他发布占用")
        verify_remote(build, url)
        files = pages(dist.current)
    else:
        require(dist.highest < code, "发布历史已有相同或更高版本号，请重新出包")
        require(plan["base"] == dist.head == dist.remote_head(), "发布仓库已变化，禁止覆盖，请核查")
        require(highest_remote(records, build.tag) < code, "versionCode 已被占用，请提升版本重新出包")
        item = resume(build, item, plan, body)
        files = prepare(build, item, dist, plan)
        try:
            dist.switch(files, build.version)
        except (ReleaseError, OSError, subprocess.TimeoutExpired):
            print("Release 可能已公开，请核对远端 main 和下载入口，必要时将未采用的版本转回草稿。")
            raise
    print("正在匿名核对首页和清单。若未通过，请稍后用 --publish-only 复核。")
    check_public(cnb, files)


def inspect(cnb, probe):
    if probe is not None:
        cnb.raw("README.md")
        data = cnb.apk(probe)
        print(f"匿名读取成功，APK {len(data)} 字节\nSHA-256 {sha256(data)}")
        return
    current = json.loads(cnb.raw("latest.json"))
    url = current["apkUrl"]
    data = cnb.apk(url)
    require(len(data) == current["size"] and sha256(data) == current["sha256"], "线上 APK 校验失败")
    require(f"]({url})".encode() in cnb.raw("README.md"), "首页下载入口与清单不一致")
    print(f"线上版本 {current['versionName']}（{current['versionCode']}）\nAPK {url}")
    print(f"SHA-256 {current['sha256']}\n首页 {cnb.home}\n二维码 {qr_code(cnb)}")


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


def main():
    args = arguments()
    cnb = Cnb()
    if args.init:
        return initialize(cnb, args.publish_probe)
    if args.latest or args.probe is not None:
        return inspect(cnb, args.probe)
    build = Build(cnb, args.version)
    with tempfile.TemporaryDirectory() as folder:
        dist = Distribution(cnb, folder)
        if args.publish_only:
            build.load()
        else:
            records = cnb.records()
            require(build.tag not in records, "已有同名发布记录，请提升版本或使用 --publish-only")
            build.build(max(highest_local(), highest_remote(records), dist.highest) + 1)
        if not args.build_only:
            qr = qr_code(cnb)
            publish(build, args.notes, dist)
            print(f"已确认 {build.tag}，SHA-256 {build.meta['sha256']}\n首页 {cnb.home}\n二维码 {qr}")


if __name__ == "__main__":
    try:
        main()
    except ReleaseError as error:
        sys.exit(str(error))
    except subprocess.CalledProcessError as error:
        sys.exit(f"{error.cmd[0]} 失败，请检查上面的命令输出")
    except (OSError, subprocess.TimeoutExpired, HTTPException) as error:
        sys.exit(f"文件或网络操作失败（{type(error).__name__}），请检查后重试")
    except (ValueError, KeyError, IndexError, TypeError, AttributeError):
        sys.exit("本地产物记录、远端接口或公开文件格式异常，请检查后重试")
    except KeyboardInterrupt:
        sys.exit("操作已中断，若已开始上传请先核实远端状态，再用 --publish-only 复核。")

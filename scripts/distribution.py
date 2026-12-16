"""在临时目录初始化发布仓库或快进切换下载入口，保持源码仓库的 Git 状态。"""

import base64
import json
import os
import re
import subprocess
from pathlib import Path

from cnb import VERSION, ReleaseError, require


class Distribution:
    def __init__(self, cnb, directory, initialize=False):
        self.directory = Path(directory)
        self.cnb = cnb
        remote = cnb.home + ".git"
        if self.git("ls-remote", remote):
            self.git("clone", "--no-tags", "--single-branch", "--no-checkout", remote, ".")
        else:
            require(initialize, "发布仓库为空，请先执行 ./release.sh --init")
            self.initialize(remote)
        require(self.git("branch", "--show-current") == "main", "请先初始化公开发布仓库及默认分支 main")
        self.head = self.git("rev-parse", "HEAD")
        self.git("read-tree", "HEAD")
        paths = self.git("ls-files").splitlines()
        require("README.md" in paths and "app/build.gradle" not in paths, "请检查发布仓库，需独立仓库和 README.md")
        self.current = None
        if "latest.json" in paths:
            self.current = json.loads(self.git("show", "HEAD:latest.json"))
            require(type(self.current["versionCode"]) is int, "远端版本记录损坏")
        # 撤回会让清单回退、Release 转为草稿。其他机器仍可从 main 的历史找回已发过的最大编号。
        history = self.git("log", "--format=", "-p", "--", "latest.json")
        codes = re.findall(r'^\+.*?"versionCode"\s*:\s*(\d+)', history, re.M)
        self.highest = max([self.current["versionCode"] if self.current else 0, *map(int, codes)])

    def initialize(self, remote):
        self.cnb.auth()
        self.git("init", "--initial-branch=main")
        self.git("remote", "add", "origin", remote)
        readme = "# 摸鱼听盘\n\nAndroid 版下载入口准备中。\n"
        tree = self.tree({"README.md": readme.encode()})
        commit = self.git("commit-tree", tree, "-m", "初始化摸鱼听盘发布仓库")
        self.git("update-ref", "HEAD", commit, "")
        # 再检查所有引用，包括标签和非默认分支。独立根提交的普通推送无法覆盖并发创建的 main。
        require(not self.git("ls-remote", "origin", authenticated=True), "远端已有引用，停止初始化，请重新核查")
        try:
            self.git("push", "origin", "HEAD:refs/heads/main", authenticated=True)
        except (ReleaseError, subprocess.TimeoutExpired):
            raise ReleaseError("初始化推送未确认，请核查发布仓库后重试 --init")
        require(self.remote_head() == commit, "初始化后 main 已发生变化，请核查发布仓库")

    def git(self, *args, data=None, authenticated=False):
        env = {key: value for key, value in os.environ.items() if not key.startswith("GIT_")}
        env.update(GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull, GIT_TERMINAL_PROMPT="0",
                   GIT_AUTHOR_NAME="listen-stock", GIT_AUTHOR_EMAIL="release@localhost",
                   GIT_COMMITTER_NAME="listen-stock", GIT_COMMITTER_EMAIL="release@localhost")
        if authenticated:
            basic = base64.b64encode(("cnb:" + self.cnb.token).encode()).decode()
            env.update(GIT_CONFIG_COUNT="1", GIT_CONFIG_KEY_0="http.https://cnb.cool/.extraHeader",
                       GIT_CONFIG_VALUE_0="Authorization: Basic " + basic)
        result = subprocess.run(["git", "-c", "http.followRedirects=false", *args], env=env,
                                cwd=self.directory, input=data, capture_output=True, timeout=90)
        require(result.returncode == 0, f"发布仓库 git {args[0]} 失败，请检查仓库、权限或网络")
        return result.stdout.decode().strip()

    def remote_head(self):
        return self.git("ls-remote", "origin", "refs/heads/main").split()[0]

    def tree(self, files):
        for name, data in files.items():
            blob = self.git("hash-object", "-w", "--stdin", data=data)
            self.git("update-index", "--add", "--cacheinfo", f"100644,{blob},{name}")
        return self.git("write-tree")

    def switch(self, files, version):
        # 只移除本工具生成的旧版本二维码，历史提交及其他图片保留。
        for path in self.git("ls-files", "--", "download-*.png").splitlines():
            if path not in files and re.fullmatch(r"download-" + VERSION + r"\.png", path):
                self.git("update-index", "--force-remove", "--", path)
        commit = self.git("commit-tree", self.tree(files), "-p", self.head, "-m", f"发布摸鱼听盘 {version}")
        require(self.remote_head() == self.head, "main 已被其他发布者更新，停止发布")
        # 只允许快进推送。连接中断时，先检查提交是否已经落到远端。
        try:
            self.git("push", "origin", commit + ":refs/heads/main", authenticated=True)
        except (ReleaseError, subprocess.TimeoutExpired):
            try:
                head = self.remote_head()
            except (OSError, ReleaseError, IndexError, subprocess.TimeoutExpired):
                raise ReleaseError("推送结果未知，请先核查远端，再用 --publish-only 复核")
            require(head != self.head, "推送未生效，远端仍为旧版，请检查权限或重试")
            require(head == commit, "远端 main 已被其他提交更新，请人工核查发布结果")


def qr_name(manifest):
    return f"download-{manifest['versionName']}.png"


def pages(manifest):
    version = manifest["versionName"]
    readme = f"""# 摸鱼听盘

[下载 Android 安装包 {version}]({manifest['apkUrl']})　·　{manifest['size'] / 1048576:.1f} MiB

支持 Android 13 及以上版本。发布日期 {manifest['publishedAt']}。

**手机扫码下载 {version}**

![摸鱼听盘 {version} 安装包下载二维码](./{qr_name(manifest)})

## 安装说明

1. 用手机扫码或点击上方链接下载 APK。若扫码后无法下载，请在系统浏览器中打开链接。
2. 打开安装包，如有提示，请允许当前来源安装应用，并在系统页面确认。
3. 已安装 `cn.pbstar.listenstock` 正式版的用户可直接覆盖升级。更新会中断监听，请安装后重新打开应用。

如遇签名冲突，请核对原安装包来源，不要卸载，以免丢失自选股和提醒设置。

SHA-256 校验值

    {manifest['sha256']}

[查看使用指南](https://github.com/pbstar/listen-stock)
"""
    data = (json.dumps(manifest, ensure_ascii=False, indent=2) + "\n").encode()
    return {"latest.json": data, "README.md": readme.encode()}

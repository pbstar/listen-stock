"""只在临时目录编译纯 Java 规则，发布相关测试隔离所有外部读写。"""

import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path("scripts").resolve()))
from android_release import download_qr, verify_qr
from cnb import ReleaseError, sha256
from distribution import Distribution, pages, qr_name
from release import arguments, inspect, publish, release_notes, resume, verify_entry, verify_remote


class ClientRules(unittest.TestCase):
    def test_java_rules(self):
        source = Path("app/src/main/java/cn/pbstar/listenstock")
        jdk = Path(os.environ["JAVA_HOME"]) / "bin" if os.getenv("JAVA_HOME") else Path()
        with tempfile.TemporaryDirectory() as out:
            subprocess.run([jdk / "javac", "-encoding", "UTF-8", "-d", out, source / "QuoteTime.java",
                            source / "Playback.java", source / "TradingHours.java", "tests/RulesTest.java"], check=True)
            subprocess.run([jdk / "java", "-ea", "-cp", out, "cn.pbstar.listenstock.RulesTest"], check=True)

    def test_sector_catalog(self):
        sectors = json.loads(Path("app/src/main/assets/market.json").read_text(encoding="utf-8"))["sectors"]
        self.assertEqual(len(sectors), 22)
        self.assertEqual(len({row["cn"] for row in sectors}), len(sectors))
        for row in sectors:
            with self.subTest(sector=row["name"]):
                self.assertIn(len(row["us"]), range(5, 8))
                self.assertEqual(len(row["us"]), len(set(row["us"])))
                for code in row["us"]:
                    self.assertRegex(code, r"^gb_[a-z0-9_]+$")

    def test_sector_sync(self):
        watch = Path(__file__).resolve().parents[2] / "watch-stock"
        if not watch.is_dir():
            self.skipTest("未找到同级的 watch-stock 仓库")
        sectors = json.loads(Path("app/src/main/assets/market.json").read_text(encoding="utf-8"))["sectors"]
        other = json.loads((watch / "src/sectors.json").read_text(encoding="utf-8"))
        self.assertEqual(len(sectors), len(other))
        for row, peer in zip(sectors, other):
            with self.subTest(sector=row["name"]):
                self.assertEqual(row, peer)


class ReleaseNotes(unittest.TestCase):
    def test_publish_arguments(self):
        for flags in ([], ["--publish-only"]):
            with patch.object(sys, "argv", ["release.sh", "1.2", *flags, "第一条\n第二条"]):
                self.assertEqual(arguments().notes, ["第一条", "第二条"])
        with patch.object(sys, "argv", ["release.sh", "1.2", "--build-only"]):
            self.assertIsNone(arguments().notes)

    def test_lines(self):
        self.assertEqual(release_notes(" 第一条 \r\n\n 第二条 "), ["第一条", "第二条"])
        self.assertEqual(len(release_notes("a\n" * 100)), 100)
        self.assertEqual(release_notes("a" * 8192), ["a" * 8192])

    def test_invalid_notes(self):
        for notes in ("  \n ", "a\n" * 101, "中" * 2731):
            with self.subTest(length=len(notes)), self.assertRaises(ReleaseError):
                release_notes(notes)


class ReleaseRules(unittest.TestCase):
    url = "https://example.invalid/releases/1.2/app.apk"

    @classmethod
    def setUpClass(cls):
        cls.png = download_qr(cls.url)

    def setUp(self):
        self.meta = dict(versionName="1.2", versionCode=12, publishedAt="2026-12-16", minSdk=33,
                         apkUrl=self.url, size=3, sha256=sha256(b"apk"), releaseNotes=["更新"])
        self.files = pages(self.meta)
        self.files[qr_name(self.meta)] = self.png
        self.remote = Mock()
        self.remote.apk.return_value = b"apk"
        self.remote.raw.side_effect = lambda name: self.files.get(name, b"")

    def test_qr_content(self):
        verify_entry(self.remote, self.meta)
        with self.assertRaises(ReleaseError):
            verify_qr(self.png, self.url + ".old")

    def test_latest_missing_qr(self):
        self.files.pop(qr_name(self.meta))
        with self.assertRaises(ReleaseError):
            inspect(self.remote)

    def test_remote_apk(self):
        verify_remote(self.remote, self.meta)
        for changed in (dict(sha256=sha256(b"bad")), dict(size=4)):
            with self.subTest(changed=changed), self.assertRaises(ReleaseError):
                verify_remote(self.remote, {**self.meta, **changed})

    def test_link_without_embedded_image(self):
        self.files["README.md"] = self.files["README.md"].replace(b"![", b"[")
        with self.assertRaises(ReleaseError):
            verify_entry(self.remote, self.meta)

    def test_wrong_readme(self):
        self.files["README.md"] = self.files["README.md"].replace(b"download-1.2", b"download-1.1")
        with self.assertRaises(ReleaseError):
            verify_entry(self.remote, self.meta)

    def test_resume_uses_saved_draft(self):
        draft = dict(id="123", tag_name="v1.2", body="更新")
        self.remote.create.return_value = self.remote.call.return_value = draft
        with tempfile.TemporaryDirectory() as folder:
            build = Mock(directory=Path(folder), tag="v1.2", cnb=self.remote)
            plan = dict(base="base", releaseNotes=["更新"])
            record = build.directory / "publish.json"
            record.write_text(json.dumps(plan), encoding="utf-8")
            resume(build, None, plan, "更新")
            saved = json.loads(record.read_bytes())
            self.assertEqual(saved, dict(plan, releaseId="123"))
            self.assertEqual(resume(build, None, saved, "更新"), draft)
        self.remote.create.assert_called_once_with("v1.2", "更新", "base")
        self.remote.call.assert_called_once_with("/123")

    def test_published_retry_requires_qr(self):
        self.files[qr_name(self.meta)] = b"broken"
        self.remote.records.return_value = {"v1.2": dict(body="body", draft=False)}
        build = Mock(meta=self.meta, tag="v1.2", cnb=self.remote)
        dist = Mock(current=self.meta)
        plan = dict(publishedAt=self.meta["publishedAt"], releaseNotes=self.meta["releaseNotes"])
        with patch("release.plan_release", return_value=plan), patch("release.description", return_value="body"):
            with self.assertRaisesRegex(ReleaseError, "二维码"):
                publish(build, ["更新"], dist)
        dist.switch.assert_not_called()

    def test_cleanup_only_generated_images(self):
        dist = Distribution.__new__(Distribution)
        dist.git = Mock(side_effect=["download-1.0.png\ndownload-1.2.png\ndownload-help.png", "", "id", ""])
        dist.head = "base"
        dist.remote_head = Mock(return_value="base")
        dist.tree = Mock(return_value="tree")
        dist.switch(self.files, "1.2")
        removed = [args.args[-1] for args in dist.git.call_args_list if args.args[0] == "update-index"]
        self.assertEqual(removed, ["download-1.0.png"])

import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


SCRIPT = Path(__file__).resolve().with_name("patch_manager.py")


class PatchManagerTests(unittest.TestCase):

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)

        subprocess.run(
            ["git", "init", "-q"],
            cwd=self.root,
            check=True
        )

        subprocess.run(
            ["git", "config", "user.email", "test@example.com"],
            cwd=self.root,
            check=True
        )

        subprocess.run(
            ["git", "config", "user.name", "Test"],
            cwd=self.root,
            check=True
        )

        self.file = self.root / "sample.txt"
        self.file.write_text("старый текст\n", encoding="utf-8")

        self.patch = self.root / "update.patch"
        self.patch.write_text(
            "--- a/sample.txt\n"
            "+++ b/sample.txt\n"
            "@@ -1 +1 @@\n"
            "-старый текст\n"
            "+новый текст\n",
            encoding="utf-8"
        )

    def tearDown(self):
        self.temp.cleanup()

    def run_manager(self, action, answer=None):
        env = os.environ.copy()
        env["PYTHONIOENCODING"] = "utf-8"

        return subprocess.run(
            [sys.executable, str(SCRIPT), action, str(self.patch)],
            cwd=self.root,
            input=answer,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            env=env
        )

    def test_valid_patch_check(self):
        result = self.run_manager("check")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("sample.txt", result.stdout)
        self.assertEqual(self.file.read_text(encoding="utf-8"), "старый текст\n")

    def test_preview_does_not_apply(self):
        result = self.run_manager("preview")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("+новый текст", result.stdout)
        self.assertEqual(self.file.read_text(encoding="utf-8"), "старый текст\n")

    def test_apply_creates_backup(self):
        result = self.run_manager("apply", "APPLY\n")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual(self.file.read_text(encoding="utf-8"), "новый текст\n")

        backups = list((self.root / "backups").glob("patch-*"))
        self.assertEqual(len(backups), 1)

        backup = backups[0] / "sample.txt"
        self.assertTrue(backup.is_file())
        self.assertEqual(backup.read_text(encoding="utf-8"), "старый текст\n")

    def test_cancel_does_not_apply(self):
        result = self.run_manager("apply", "NO\n")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual(self.file.read_text(encoding="utf-8"), "старый текст\n")
        self.assertFalse((self.root / "backups").exists())

    def test_malformed_patch_is_rejected(self):
        self.patch.write_text("это не Git-патч\n", encoding="utf-8")
        result = self.run_manager("check")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("[ОШИБКА]", result.stdout)

    def test_path_traversal_is_rejected(self):
        self.patch.write_text(
            "--- a/../outside.txt\n"
            "+++ b/../outside.txt\n"
            "@@ -1 +1 @@\n"
            "-старый текст\n"
            "+новый текст\n",
            encoding="utf-8"
        )
        result = self.run_manager("check")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("[ОШИБКА]", result.stdout)


if __name__ == "__main__":
    unittest.main(verbosity=2)

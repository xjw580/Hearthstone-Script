"""
验证项目规范 Hook 的事件处理和枚举检查
@author 肖嘉威
@date 2026/11/12 12:06
"""

import json
import subprocess
import tempfile
import unittest
from pathlib import Path

from project_rules import enum_names, handle


class ProjectRulesTest(unittest.TestCase):
    def test_kotlin_nested_multiline_and_escaped_names(self):
        source = "enum\nclass Bad {} class Outer { enum class `Nested` {} } enum class GoodEnum {}"
        self.assertEqual(list(enum_names(source, True)), ["Bad", "Nested"])

    def test_comments_and_strings(self):
        source = (
            '// enum class Fake {}\n'
            '/* outer /* enum class Fake {} */ comment */\n'
            'val text = "enum class Fake {}"\n'
            'val raw = """enum class Fake {}"""\n'
            'enum /* explanation */ class Real {}'
        )
        self.assertEqual(list(enum_names(source, True)), ["Real"])

    def test_java(self):
        self.assertEqual(
            list(enum_names('public enum Bad {} enum GoodEnum {} String s = "enum Fake {}";', False)),
            ["Bad"],
        )

    def test_unicode(self):
        self.assertEqual(list(enum_names("enum class 状态 {} enum class 状态Enum {}", True)), ["状态"])

    def test_unclosed_comment(self):
        with self.assertRaises(ValueError):
            list(enum_names("/* unfinished", True))

    def test_lifecycle(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            subprocess.run(["git", "init", "-q", str(root)], check=True)
            skill = root / ".agents/skills/hs-dev/SKILL.md"
            skill.parent.mkdir(parents=True)
            skill.write_text("项目规范", encoding="utf-8")
            source = root / "Sample.kt"
            source.write_text("enum class Existing {}", encoding="utf-8")
            state = root / "state.json"
            start = handle({"hook_event_name": "SessionStart"}, root, state)
            self.assertEqual(start["hookSpecificOutput"]["additionalContext"], "项目规范")
            self.assertEqual(handle({"hook_event_name": "Stop"}, root, state), {})
            source.write_text("enum class Existing {} enum class Added {}", encoding="utf-8")
            compact = handle({"hook_event_name": "SessionStart", "source": "compact"}, root, state)
            self.assertEqual(compact["hookSpecificOutput"]["additionalContext"], "项目规范")
            handle({"hook_event_name": "UserPromptSubmit"}, root, state)
            subprocess.run(["git", "-C", str(root), "add", "Sample.kt"], check=True)
            subprocess.run([
                "git", "-C", str(root), "-c", "user.name=Hook Test",
                "-c", "user.email=hook@example.invalid", "-c", "commit.gpgsign=false",
                "-c", "core.hooksPath=" + str(root / "no-hooks"),
                "commit", "-qm", "fixture",
            ], check=True)
            blocked = handle({"hook_event_name": "Stop"}, root, state)
            self.assertEqual(blocked["decision"], "block")
            self.assertIn("Added", blocked["reason"])
            self.assertNotIn("Existing", blocked["reason"])
            stopped = handle({"hook_event_name": "Stop", "stop_hook_active": True}, root, state)
            self.assertFalse(stopped["continue"])
            source.write_text("enum class Existing {} enum class AddedEnum {}", encoding="utf-8")
            self.assertEqual(handle({"hook_event_name": "Stop"}, root, state), {})

    def test_missing_baseline_is_not_success(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            with self.assertRaises(FileNotFoundError):
                handle({"hook_event_name": "Stop"}, root, root / "missing.json")


if __name__ == "__main__":
    unittest.main()

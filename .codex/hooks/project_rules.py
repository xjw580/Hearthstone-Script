"""
注入项目开发规范并检查会话中的枚举命名
@author 肖嘉威
@date 2026/11/12 12:05
"""

import hashlib
import json
import re
import subprocess
import sys
import tempfile
from collections import Counter
from pathlib import Path


TOKEN = re.compile(
    r'//[^\n]*|/\*|"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|'
    r"'(?:\\.|[^'\\])*'|`[^`]*`|(?:[^\W\d]|[$_])[\w$]*|[^\s]",
    re.UNICODE,
)


def enum_names(source, kotlin):
    """读取代码中的枚举类型名，忽略注释和字符串。"""
    tokens = []
    position = 0
    while match := TOKEN.search(source, position):
        token = match.group()
        position = match.end()
        if token == "/*":
            depth = 1
            while depth:
                boundary = re.search(r"/\*|\*/", source[position:])
                if boundary is None:
                    raise ValueError("块注释未闭合")
                marker = boundary.group()
                position += boundary.end()
                depth += 1 if marker == "/*" and kotlin else -1 if marker == "*/" else 0
            continue
        if token.startswith(("//", '"', "'")):
            continue
        tokens.append(token)
    for index, token in enumerate(tokens):
        if token != "enum":
            continue
        offset = 2 if kotlin else 1
        if kotlin and tokens[index + 1:index + 2] != ["class"]:
            continue
        if index + offset < len(tokens):
            name = tokens[index + offset].strip("`")
            if not name.endswith("Enum"):
                yield name


def violations(root):
    """统计仓库源码中的枚举命名问题，包括未跟踪源码。"""
    result = subprocess.run(
        ["git", "-C", str(root), "ls-files", "-z", "--cached", "--others",
         "--exclude-standard", "--", "*.kt", "*.java"],
        check=True, capture_output=True,
    )
    counts = Counter()
    for relative in set(result.stdout.decode("utf-8").split("\0")) - {""}:
        path = root / relative
        if path.is_file():
            for name in enum_names(path.read_text(encoding="utf-8-sig"), path.suffix == ".kt"):
                counts[f"{relative}: {name}"] += 1
    return counts


def handle(event, root, state_path):
    """处理规范加载和结束检查事件。"""
    kind = event["hook_event_name"]
    if kind in ("SessionStart", "UserPromptSubmit"):
        if not state_path.exists():
            state_path.write_text(
                json.dumps(dict(violations(root)), ensure_ascii=False), encoding="utf-8"
            )
        skill = root / ".agents/skills/hs-dev/SKILL.md"
        return {
            "hookSpecificOutput": {
                "hookEventName": kind,
                "additionalContext": skill.read_text(encoding="utf-8"),
            }
        }
    if kind != "Stop":
        raise ValueError(f"不支持的 Hook 事件：{kind}")
    baseline = Counter(json.loads(state_path.read_text(encoding="utf-8")))
    added = violations(root) - baseline
    if not added:
        return {}
    details = "\n".join(f"- {name}（{count} 处）" for name, count in sorted(added.items()))
    reason = (
        "枚举命名检查未通过，本会话新增的枚举类型名必须以 Enum 结尾：\n"
        + details
        + "\n请通过 IDEA 的 rename_refactoring 修正本次引入的问题，然后重新验证。"
    )
    if event.get("stop_hook_active", False):
        return {"continue": False, "stopReason": reason, "systemMessage": reason}
    return {"decision": "block", "reason": reason}


def main():
    event = json.load(sys.stdin)
    root = Path(__file__).resolve().parents[2]
    identity = hashlib.sha256(
        (str(root) + "\0" + event["session_id"]).encode("utf-8")
    ).hexdigest()
    state_dir = Path(tempfile.gettempdir()) / "hs-dev-hooks"
    state_dir.mkdir(exist_ok=True)
    try:
        output = handle(event, root, state_dir / f"{identity}.json")
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        output = {
            "continue": False,
            "stopReason": f"项目规范 Hook 执行失败：{error}",
            "systemMessage": f"项目规范 Hook 执行失败：{error}",
        }
    print(json.dumps(output, ensure_ascii=False))


if __name__ == "__main__":
    main()

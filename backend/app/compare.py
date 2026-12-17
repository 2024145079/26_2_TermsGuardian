"""같은 서비스 약관의 이전/현재 버전을 조항 단위로 비교한다."""
from __future__ import annotations

import re
from difflib import SequenceMatcher

from .textutil import normalize

ARTICLE = re.compile(r"(?m)^\s*(제\s*\d+\s*조(?:의\s*\d+)?)\s*(\([^)\n]*\)|【[^】\n]*】)?")
IMPORTANT_WORDS = [
    "환불", "해지", "위약금", "자동", "갱신", "결제", "요금", "제3자", "제공", "위탁", "국외",
    "책임", "면책", "손해", "변경", "중단", "정지", "관할", "중재", "개인정보", "위치", "광고",
]


def split_clauses(text: str) -> list[dict]:
    """'제N조(제목)' 기준으로 나눈다. 조항 표시가 없으면 문단 단위."""
    marks = list(ARTICLE.finditer(text))
    if len(marks) >= 2:
        clauses = []
        for i, m in enumerate(marks):
            end = marks[i + 1].start() if i + 1 < len(marks) else len(text)
            key = re.sub(r"\s+", "", m.group(1))
            clauses.append({"key": key, "title": (m.group(2) or "").strip("()【】"), "text": text[m.start():end].strip()})
        return clauses
    paras = [p.strip() for p in re.split(r"\n\s*\n", text) if p.strip()]
    return [{"key": f"문단{i + 1}", "title": p[:30], "text": p} for i, p in enumerate(paras)]


def _important(text: str) -> bool:
    return any(w in text for w in IMPORTANT_WORDS)


def compare(old_text: str, new_text: str) -> dict:
    old = split_clauses(old_text)
    new = split_clauses(new_text)
    # 조 번호가 바뀌어도 따라갈 수 있게 제목으로도 매칭
    old_by_key = {c["key"]: c for c in old}
    old_by_title = {c["title"]: c for c in old if c["title"]}
    used: set[str] = set()
    changes: list[dict] = []

    for c in new:
        prev = old_by_key.get(c["key"])
        if prev is None or (c["title"] and prev["title"] and prev["title"] != c["title"]):
            prev = old_by_title.get(c["title"], prev) if c["title"] else prev
        if prev is None or prev["key"] in used:
            changes.append({"type": "added", "key": c["key"], "title": c["title"], "new": c["text"], "important": _important(c["text"])})
            continue
        used.add(prev["key"])
        if normalize(prev["text"]) != normalize(c["text"]):
            ratio = SequenceMatcher(None, prev["text"], c["text"], autojunk=False).ratio()
            changes.append({
                "type": "modified", "key": c["key"], "title": c["title"],
                "old": prev["text"], "new": c["text"], "similarity": round(ratio, 3),
                "important": _important(prev["text"] + c["text"]),
            })

    for c in old:
        if c["key"] not in used:
            changes.append({"type": "removed", "key": c["key"], "title": c["title"], "old": c["text"], "important": _important(c["text"])})

    return {
        "changed": bool(changes),
        "important_changed": any(c["important"] for c in changes),
        "counts": {t: sum(1 for c in changes if c["type"] == t) for t in ("added", "removed", "modified")},
        "changes": changes,
    }

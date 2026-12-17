"""원문 검색과 인용 검증.

LLM 은 원문에 없는 문장을 '인용'할 수 있다. 그래서 분석 결과의 모든 인용문은
원문과 대조해 실제 위치(start, end)를 찾은 것만 verified=True 로 표시한다.
"""
from __future__ import annotations

import re
from dataclasses import dataclass
from difflib import SequenceMatcher

_WS = re.compile(r"\s+")
_QUOTES = str.maketrans({"“": '"', "”": '"', "‘": "'", "’": "'", "「": '"', "」": '"'})


def _normalize_with_map(text: str) -> tuple[str, list[int]]:
    """공백을 하나로 줄이고 따옴표를 통일한 문자열과, 정규화 위치 → 원래 위치 매핑."""
    out: list[str] = []
    mapping: list[int] = []
    prev_space = False
    for i, ch in enumerate(text.translate(_QUOTES)):
        if ch.isspace():
            if prev_space or not out:
                continue
            out.append(" ")
            mapping.append(i)
            prev_space = True
        else:
            out.append(ch.lower())
            mapping.append(i)
            prev_space = False
    return "".join(out), mapping


def normalize(text: str) -> str:
    return _normalize_with_map(text)[0].strip()


@dataclass
class Match:
    start: int
    end: int
    score: float  # 1.0 = 정확히 일치


def find_quote(full_text: str, quote: str, min_score: float = 0.85) -> Match | None:
    """인용문의 원문 위치를 찾는다. 정확 일치 → 유사 일치 순."""
    quote_n = normalize(quote)
    if len(quote_n) < 4:
        return None
    norm, mapping = _normalize_with_map(full_text)

    idx = norm.find(quote_n)
    if idx >= 0:
        return Match(mapping[idx], mapping[idx + len(quote_n) - 1] + 1, 1.0)

    # 유사 일치: 인용문의 앞부분을 기준점으로 후보를 찾고, 같은 길이 창에서 비교
    best: Match | None = None
    anchors = {quote_n[:12], quote_n[len(quote_n) // 2 : len(quote_n) // 2 + 12], quote_n[-12:]}
    qlen = len(quote_n)
    candidates: set[int] = set()
    for a in anchors:
        if len(a) < 6:
            continue
        for m in re.finditer(re.escape(a), norm):
            offset = quote_n.find(a)
            candidates.add(max(0, m.start() - offset))
    for c in candidates:
        window = norm[c : c + qlen]
        score = SequenceMatcher(None, quote_n, window, autojunk=False).ratio()
        if score >= min_score and (best is None or score > best.score):
            end_idx = min(c + qlen, len(mapping)) - 1
            best = Match(mapping[c], mapping[end_idx] + 1, round(score, 3))
    return best


def search(full_text: str, query: str, context: int = 40, limit: int = 50) -> list[dict]:
    """대소문자·공백 차이를 무시하는 키워드 검색. 일치 위치와 앞뒤 문맥을 돌려준다."""
    q = normalize(query)
    if not q:
        return []
    norm, mapping = _normalize_with_map(full_text)
    results = []
    for m in re.finditer(re.escape(q), norm):
        s = mapping[m.start()]
        e = mapping[m.end() - 1] + 1
        results.append(
            {
                "start": s,
                "end": e,
                "before": full_text[max(0, s - context) : s],
                "match": full_text[s:e],
                "after": full_text[e : e + context],
            }
        )
        if len(results) >= limit:
            break
    return results

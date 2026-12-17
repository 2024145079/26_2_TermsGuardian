"""수집한 약관 원문과 '원문 위치' 정보를 담는 모델.

모든 수집 방식(HTML, PDF, 접근성 텍스트, OCR, 직접 입력)은 결국
하나의 full_text 로 합쳐지고, full_text 의 문자 구간(start~end)마다
수집 방식별 위치 정보(locator)가 붙는다.

- 기본 위치: full_text 안의 문자 offset (모든 방식 공통, 검색에도 사용)
- 추가 위치: HTML 선택자 / PDF 페이지 / OCR 좌표 / 접근성 노드 순서 등
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any


@dataclass
class Segment:
    start: int
    end: int
    locator: dict[str, Any]


@dataclass
class Document:
    source_type: str  # html | pdf | accessibility | ocr | text
    full_text: str = ""
    title: str | None = None
    source_url: str | None = None
    segments: list[Segment] = field(default_factory=list)
    links: list[str] = field(default_factory=list)  # 문서 안에서 발견한 PDF/약관 링크

    @classmethod
    def from_parts(
        cls,
        source_type: str,
        parts: list[tuple[str, dict[str, Any]]],
        title: str | None = None,
        source_url: str | None = None,
        links: list[str] | None = None,
    ) -> "Document":
        """(텍스트 조각, locator) 목록을 이어 붙여 Document 를 만든다."""
        buf: list[str] = []
        segments: list[Segment] = []
        pos = 0
        for text, locator in parts:
            text = text.strip()
            if not text:
                continue
            if buf:
                buf.append("\n")
                pos += 1
            segments.append(Segment(pos, pos + len(text), locator))
            buf.append(text)
            pos += len(text)
        return cls(
            source_type=source_type,
            full_text="".join(buf),
            title=title,
            source_url=source_url,
            segments=segments,
            links=links or [],
        )

    def locator_at(self, start: int, end: int) -> dict[str, Any] | None:
        """문자 구간과 겹치는 첫 segment 의 locator. 여러 OCR 블록에 걸치면 bbox 를 합친다."""
        hits = [s for s in self.segments if s.start < end and s.end > start]
        if not hits:
            return None
        first = dict(hits[0].locator)
        if first.get("type") == "ocr" and len(hits) > 1:
            # 같은 캡처 화면(frame)에 있는 상자끼리만 합친다
            boxes = [
                h.locator["bbox"] for h in hits
                if h.locator.get("bbox") and h.locator.get("frame") == first.get("frame")
            ]
            if boxes:
                x1 = min(b[0] for b in boxes)
                y1 = min(b[1] for b in boxes)
                x2 = max(b[0] + b[2] for b in boxes)
                y2 = max(b[1] + b[3] for b in boxes)
                first["bbox"] = [x1, y1, x2 - x1, y2 - y1]
        if first.get("type") == "html" and self.source_url:
            first["text_fragment_url"] = text_fragment_url(
                self.source_url, self.full_text[start:end]
            )
        return first

    def summary(self) -> dict[str, Any]:
        return {
            "title": self.title,
            "source_url": self.source_url,
            "source_type": self.source_type,
            "char_count": len(self.full_text),
        }


def text_fragment_url(url: str, quote: str) -> str:
    """웹 Text Fragment(#:~:text=) 링크. 긴 문장은 앞/뒤 몇 단어로 범위를 지정한다."""
    from urllib.parse import quote as q

    words = quote.split()
    base = url.split("#")[0]
    if len(words) <= 8:
        return f"{base}#:~:text={q(' '.join(words), safe='')}"
    start = " ".join(words[:4])
    end = " ".join(words[-4:])
    return f"{base}#:~:text={q(start, safe='')},{q(end, safe='')}"

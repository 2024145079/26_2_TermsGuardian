"""약관 원문 수집기: HTML, PDF, 그리고 앱이 보내 준 접근성/OCR/직접 입력 텍스트."""
from __future__ import annotations

import io
import ipaddress
import re
import socket
from typing import Any
from urllib.parse import urljoin, urlparse

import httpx
from bs4 import BeautifulSoup, Tag
from pypdf import PdfReader

from .document import Document

MAX_BYTES = 5 * 1024 * 1024
TIMEOUT = 15.0
USER_AGENT = "Mozilla/5.0 (Linux; Android 14) TermsGuardian/1.0"

BLOCK_TAGS = ["h1", "h2", "h3", "h4", "h5", "h6", "p", "li", "td", "th", "dt", "dd", "pre"]
TERMS_LINK_HINTS = re.compile(r"(terms|privacy|policy|agreement|약관|개인정보|처리방침|\.pdf($|\?))", re.I)


class CollectError(Exception):
    pass


# ---------------------------------------------------------------- 안전장치
def _check_public_url(url: str) -> None:
    """서버가 사용자가 준 URL 을 대신 요청하므로 내부망 접근(SSRF)을 막는다."""
    parsed = urlparse(url)
    if parsed.scheme not in ("http", "https") or not parsed.hostname:
        raise CollectError("http(s) 주소만 수집할 수 있습니다.")
    try:
        infos = socket.getaddrinfo(parsed.hostname, None)
    except socket.gaierror as e:
        raise CollectError(f"주소를 찾을 수 없습니다: {parsed.hostname}") from e
    for info in infos:
        ip = ipaddress.ip_address(info[4][0])
        if ip.is_private or ip.is_loopback or ip.is_link_local or ip.is_reserved:
            raise CollectError("내부 네트워크 주소는 수집할 수 없습니다.")


def fetch_url(url: str, client: httpx.Client | None = None) -> Document:
    """URL 을 받아 HTML 이면 HTML 파서, PDF 면 PDF 파서로 Document 를 만든다."""
    _check_public_url(url)
    own = client is None
    client = client or httpx.Client(
        timeout=TIMEOUT, follow_redirects=True, headers={"User-Agent": USER_AGENT}
    )
    try:
        resp = client.get(url)
        resp.raise_for_status()
    except httpx.HTTPError as e:
        raise CollectError(f"페이지를 가져오지 못했습니다: {e}") from e
    finally:
        if own:
            client.close()

    content = resp.content[:MAX_BYTES]
    ctype = resp.headers.get("content-type", "").lower()
    final_url = str(resp.url)
    if "pdf" in ctype or final_url.lower().split("?")[0].endswith(".pdf") or content[:5] == b"%PDF-":
        return parse_pdf(content, final_url)
    return parse_html(content.decode(resp.encoding or "utf-8", errors="replace"), final_url)


# ---------------------------------------------------------------- HTML
def _css_path(el: Tag) -> str:
    """요소의 CSS 선택자. id 가 있으면 #id, 없으면 nth-of-type 경로."""
    parts: list[str] = []
    node: Tag | None = el
    while node is not None and isinstance(node, Tag) and node.name not in ("[document]", "html"):
        if node.get("id"):
            parts.append(f"#{node['id']}")
            break
        siblings = [s for s in node.parent.find_all(node.name, recursive=False)] if node.parent else [node]
        idx = siblings.index(node) + 1 if node in siblings else 1
        parts.append(f"{node.name}:nth-of-type({idx})")
        node = node.parent  # type: ignore[assignment]
    return " > ".join(reversed(parts))


def parse_html(html: str, url: str | None = None) -> Document:
    soup = BeautifulSoup(html, "html.parser")
    title = soup.title.get_text(strip=True) if soup.title else None

    links: list[str] = []
    for a in soup.find_all("a", href=True):
        href = urljoin(url or "", a["href"])
        if TERMS_LINK_HINTS.search(href) or TERMS_LINK_HINTS.search(a.get_text(" ", strip=True)):
            if href not in links:
                links.append(href)

    for t in soup(["script", "style", "noscript", "nav", "header", "footer", "svg", "form"]):
        t.decompose()

    parts: list[tuple[str, dict[str, Any]]] = []
    for el in soup.find_all(BLOCK_TAGS):
        # 안쪽에 다른 블록 태그가 있으면 안쪽 요소에서 처리
        if el.find(BLOCK_TAGS):
            continue
        text = re.sub(r"\s+", " ", el.get_text(" ", strip=True))
        if len(text) < 2:
            continue
        parts.append((text, {"type": "html", "selector": _css_path(el), "tag": el.name}))

    # 블록 태그가 거의 없는 페이지(div 로만 된 페이지 등)는 줄 단위로 대체
    body = soup.body or soup
    body_len = len(re.sub(r"\s+", "", body.get_text()))
    block_len = sum(len(re.sub(r"\s+", "", p[0])) for p in parts)
    if body_len and block_len < body_len * 0.5:
        lines = [re.sub(r"\s+", " ", ln).strip() for ln in body.get_text("\n").split("\n")]
        parts = [(ln, {"type": "html", "line": i}) for i, ln in enumerate(lines) if len(ln) > 1]

    return Document.from_parts("html", parts, title=title, source_url=url, links=links[:20])


# ---------------------------------------------------------------- PDF
def parse_pdf(data: bytes, url: str | None = None) -> Document:
    try:
        reader = PdfReader(io.BytesIO(data))
    except Exception as e:  # pypdf 는 다양한 예외를 던진다
        raise CollectError(f"PDF 를 읽지 못했습니다: {e}") from e
    parts: list[tuple[str, dict[str, Any]]] = []
    for page_no, page in enumerate(reader.pages, start=1):
        text = page.extract_text() or ""
        for para_no, para in enumerate(re.split(r"\n\s*\n", text)):
            para = re.sub(r"\s+", " ", para).strip()
            if para:
                parts.append((para, {"type": "pdf", "page": page_no, "paragraph": para_no}))
    title = None
    try:
        title = reader.metadata.title if reader.metadata else None
    except Exception:
        pass
    return Document.from_parts("pdf", parts, title=title, source_url=url)


# ---------------------------------------------------------------- 앱이 보낸 텍스트
def from_client_text(
    source_type: str,
    text: str | None,
    blocks: list[dict[str, Any]] | None,
    title: str | None = None,
    source_url: str | None = None,
    package_name: str | None = None,
) -> Document:
    """접근성 노드 텍스트, OCR 블록, 공유하기/직접 입력 텍스트를 Document 로 만든다.

    blocks 예시
      접근성: {"text": "...", "node_index": 12, "view_id": "com.app:id/body"}
      OCR   : {"text": "...", "bbox": [x, y, w, h], "frame": 0}
    """
    parts: list[tuple[str, dict[str, Any]]] = []
    if blocks:
        for i, b in enumerate(blocks):
            loc: dict[str, Any] = {"type": source_type, "block": i}
            for k in ("bbox", "frame", "node_index", "view_id", "screen_width", "screen_height"):
                if k in b and b[k] is not None:
                    loc[k] = b[k]
            if package_name:
                loc["package"] = package_name
            parts.append((str(b.get("text", "")), loc))
    elif text:
        for i, para in enumerate(re.split(r"\n\s*\n|\n", text)):
            parts.append((para, {"type": source_type, "paragraph": i}))
    return Document.from_parts(source_type, parts, title=title, source_url=source_url)

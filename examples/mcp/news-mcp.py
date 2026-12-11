#!/usr/bin/env python3
"""Minimal zero-dependency RSS/Atom tech news MCP server (stdio JSON-RPC 2.0).

Lesson 31 fallback MCP server: reads configured RSS/Atom feeds (via NEWS_RSS_URLS
comma-separated env var, defaulting to Hacker News frontpage RSS) and exposes
`fetch_tech_news` and `search` tools so `daily-tech-digest` works without relying
on any third-party MCP server.
"""
import datetime
import json
import os
import sys
import urllib.request
import xml.etree.ElementTree as ET

DEFAULT_RSS_URLS = [
    "https://hnrss.org/frontpage",
]
DEFAULT_TIMEOUT_SECONDS = 8
MAX_FEED_BYTES = 512 * 1024
USER_AGENT = "OryxOS-news-mcp/0.1"


def _strip_ns(tag: str) -> str:
    return tag.rsplit("}", 1)[-1].lower() if "}" in tag else tag.lower()


def _child_text(elem: ET.Element, names: tuple[str, ...]) -> str:
    for child in elem:
        if _strip_ns(child.tag) in names:
            if child.text and child.text.strip():
                return child.text.strip()
            href = child.attrib.get("href", "").strip()
            if href:
                return href
    return ""


def _parse_feed(xml_bytes: bytes, source_url: str) -> list[dict[str, str]]:
    root = ET.fromstring(xml_bytes)
    items: list[dict[str, str]] = []
    for elem in root.iter():
        tag = _strip_ns(elem.tag)
        if tag not in ("item", "entry"):
            continue
        title = _child_text(elem, ("title",))
        url = _child_text(elem, ("link",))
        published = _child_text(elem, ("pubdate", "published", "updated"))
        summary = _child_text(elem, ("description", "summary"))
        if not title:
            continue
        items.append(
            {
                "title": title,
                "url": url or source_url,
                "published_at": published or datetime.date.today().isoformat(),
                "summary": summary[:280] if summary else "",
                "source": source_url,
            }
        )
    return items


def _fetch_feeds(urls: list[str], timeout: int) -> tuple[list[dict[str, str]], list[str]]:
    collected: list[dict[str, str]] = []
    errors: list[str] = []
    for url in urls:
        req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
        try:
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                raw = resp.read(MAX_FEED_BYTES + 1)
                if len(raw) > MAX_FEED_BYTES:
                    errors.append(f"{url}: response exceeds {MAX_FEED_BYTES} bytes")
                    continue
                collected.extend(_parse_feed(raw, url))
        except Exception as exc:
            errors.append(f"{url}: {exc}")
    return collected, errors


def _rank_items(items: list[dict[str, str]], query: str, limit: int) -> list[dict[str, str]]:
    seen_titles: set[str] = set()
    unique: list[dict[str, str]] = []
    for item in items:
        key = item["title"].strip().lower()
        if key not in seen_titles:
            seen_titles.add(key)
            unique.append(item)
    keywords = [tok.lower() for tok in query.replace(",", " ").split() if tok.strip()]
    if keywords:
        unique.sort(
            key=lambda it: sum(
                1
                for kw in keywords
                if kw in it["title"].lower() or kw in it["summary"].lower()
            ),
            reverse=True,
        )
    return unique[: max(1, min(limit, 30))]


def _handle_tool_call(name: str, arguments: dict) -> dict:
    if name not in ("fetch_tech_news", "search"):
        return {
            "content": [{"type": "text", "text": f"Unknown tool: {name}"}],
            "isError": True,
        }
    cli_urls = [a.strip() for a in sys.argv[1:] if a.strip() and not a.startswith("-")]
    raw_urls = os.environ.get("NEWS_RSS_URLS", "").strip()
    if cli_urls:
        urls = cli_urls
    elif raw_urls:
        urls = [u.strip() for u in raw_urls.split(",") if u.strip()]
    else:
        urls = DEFAULT_RSS_URLS
    timeout = int(os.environ.get("NEWS_TIMEOUT_SECONDS", str(DEFAULT_TIMEOUT_SECONDS)))
    query = str(arguments.get("query", "") or "")
    date_str = str(arguments.get("date", "") or datetime.date.today().isoformat())
    limit = int(arguments.get("limit", 12) or 12)

    items, errors = _fetch_feeds(urls, timeout)
    if not items and errors:
        return {
            "content": [
                {
                    "type": "text",
                    "text": json.dumps(
                        {"date": date_str, "items": [], "errors": errors},
                        ensure_ascii=False,
                    ),
                }
            ],
            "isError": True,
        }
    ranked = _rank_items(items, query, limit)
    payload = {
        "date": date_str,
        "query": query,
        "source_count": len(urls),
        "items": ranked,
    }
    if errors:
        payload["warnings"] = errors
    return {
        "content": [{"type": "text", "text": json.dumps(payload, ensure_ascii=False)}],
        "isError": False,
    }


TOOLS_SCHEMA = [
    {
        "name": "fetch_tech_news",
        "description": "Fetch today's tech news items from configured RSS/Atom feeds.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "query": {
                    "type": "string",
                    "description": "Optional preference keywords to prioritize (e.g. 'AI chip').",
                },
                "date": {
                    "type": "string",
                    "description": "Optional target date in YYYY-MM-DD format.",
                },
                "limit": {
                    "type": "integer",
                    "description": "Maximum number of news items to return (default 12).",
                },
            },
            "additionalProperties": False,
        },
    },
    {
        "name": "search",
        "description": "Search tech news items by topic query and date from configured RSS/Atom feeds.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "query": {"type": "string"},
                "date": {"type": "string"},
                "limit": {"type": "integer"},
            },
            "required": ["query", "date"],
            "additionalProperties": False,
        },
    },
]


def main() -> None:
    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        request = json.loads(line)
        if "id" not in request:
            continue
        req_id = request["id"]
        method = request.get("method")
        params = request.get("params") or {}
        if method == "initialize":
            result = {
                "protocolVersion": params.get("protocolVersion", "2024-11-05"),
                "capabilities": {"tools": {}},
                "serverInfo": {"name": "oryxos-news-mcp", "version": "0.1.0"},
            }
        elif method == "tools/list":
            result = {"tools": TOOLS_SCHEMA}
        elif method == "tools/call":
            result = _handle_tool_call(
                str(params.get("name", "")),
                params.get("arguments") or {},
            )
        elif method == "ping":
            result = {}
        else:
            print(
                json.dumps(
                    {
                        "jsonrpc": "2.0",
                        "id": req_id,
                        "error": {"code": -32601, "message": f"Unsupported method: {method}"},
                    }
                ),
                flush=True,
            )
            continue
        print(
            json.dumps({"jsonrpc": "2.0", "id": req_id, "result": result}, ensure_ascii=False),
            flush=True,
        )


if __name__ == "__main__":
    main()

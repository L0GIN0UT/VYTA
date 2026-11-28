"""Async client for a self-hosted OpenAI-compatible chat/completions endpoint.

The base URL is whatever is configured (vLLM, llama.cpp server, Ollama). It MUST be a
self-hosted server; no hosted third-party API may be configured (ADR-0003).
"""

from __future__ import annotations

import base64
from types import TracebackType
from typing import Any, Self

import httpx

from worker.config import Settings
from worker.schemas import json_schema


class VlmError(Exception):
    """Base class for VLM client errors."""


class VlmUnavailable(VlmError):
    """Endpoint unreachable, timed out, or returned 5xx/429 (retry later)."""


class VlmBadResponse(VlmError):
    """Endpoint answered, but the payload is not a usable chat completion."""


class VlmClient:
    def __init__(self, settings: Settings, client: httpx.AsyncClient | None = None) -> None:
        self._s = settings
        self._headers: dict[str, str] = {}
        if settings.vlm_api_key:
            self._headers["Authorization"] = f"Bearer {settings.vlm_api_key}"
        self._owns_client = client is None
        self._client = client or httpx.AsyncClient(timeout=httpx.Timeout(settings.vlm_timeout_s))
        self._url = settings.vlm_base_url.rstrip("/") + "/v1/chat/completions"

    async def __aenter__(self) -> Self:
        return self

    async def __aexit__(
        self,
        exc_type: type[BaseException] | None,
        exc: BaseException | None,
        tb: TracebackType | None,
    ) -> None:
        await self.aclose()

    async def aclose(self) -> None:
        if self._owns_client:
            await self._client.aclose()

    def _payload(
        self, image_jpeg: bytes, prompt: str, extra_messages: list[dict[str, Any]]
    ) -> dict[str, Any]:
        b64 = base64.b64encode(image_jpeg).decode("ascii")
        messages: list[dict[str, Any]] = [
            {
                "role": "user",
                "content": [
                    {"type": "text", "text": prompt},
                    {"type": "image_url", "image_url": {"url": f"data:image/jpeg;base64,{b64}"}},
                ],
            },
            *extra_messages,
        ]
        body: dict[str, Any] = {
            "model": self._s.vlm_model,
            "messages": messages,
            "temperature": 0,
            "max_tokens": self._s.vlm_max_tokens,
        }
        if self._s.vlm_use_json_schema:
            body["response_format"] = {
                "type": "json_schema",
                "json_schema": {"name": "recognition", "schema": json_schema(), "strict": True},
            }
        return body

    async def complete(
        self,
        image_jpeg: bytes,
        prompt: str,
        extra_messages: list[dict[str, Any]] | None = None,
    ) -> str:
        """Return the assistant message text for one image + prompt."""
        body = self._payload(image_jpeg, prompt, extra_messages or [])
        try:
            resp = await self._client.post(self._url, json=body, headers=self._headers)
        except httpx.TimeoutException as e:
            raise VlmUnavailable(f"timeout calling {self._url}") from e
        except httpx.HTTPError as e:
            raise VlmUnavailable(f"transport error: {e}") from e
        if resp.status_code >= 500 or resp.status_code == 429:
            raise VlmUnavailable(f"server status {resp.status_code}")
        if resp.status_code >= 400:
            raise VlmBadResponse(f"client error status {resp.status_code}: {resp.text[:200]}")
        try:
            content = resp.json()["choices"][0]["message"]["content"]
        except (ValueError, KeyError, IndexError, TypeError) as e:
            raise VlmBadResponse("malformed chat completion payload") from e
        if not isinstance(content, str) or not content.strip():
            raise VlmBadResponse("empty or non-text completion content")
        return content

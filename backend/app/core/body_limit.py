"""Reject request bodies larger than a configured limit before any route parses them.

Works for both declared (Content-Length) and streamed (chunked) bodies. Photo uploads
will get their own, larger limit on their route; everything else is small JSON.
"""

import json
import re

from starlette.types import ASGIApp, Message, Receive, Scope, Send

_BODY = json.dumps(
    {
        "type": "about:blank",
        "title": "Payload Too Large",
        "status": 413,
        "code": "payload_too_large",
    }
).encode()


# A JWT-shaped bearer token: three base64url segments. Only such requests get a path override;
# the check is deliberately cheap (no signature verification at this layer).
_BEARER_JWT = re.compile(r"^Bearer [A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+$")
MAX_AUTH_HEADER_BYTES = 2048


def _has_wellformed_bearer(scope: Scope) -> bool:
    for name, value in scope["headers"]:
        if name == b"authorization":
            return len(value) < MAX_AUTH_HEADER_BYTES and bool(
                _BEARER_JWT.match(value.decode("latin-1"))
            )
    return False


async def _send_413(send: Send) -> None:
    await send(
        {
            "type": "http.response.start",
            "status": 413,
            "headers": [
                (b"content-type", b"application/problem+json"),
                (b"content-length", str(len(_BODY)).encode()),
            ],
        }
    )
    await send({"type": "http.response.body", "body": _BODY})


class BodySizeLimitMiddleware:
    def __init__(
        self, app: ASGIApp, max_bytes: int, path_overrides: dict[str, int] | None = None
    ) -> None:
        self.app = app
        self.max_bytes = max_bytes
        # Exact-path limits for routes that legitimately carry bigger bodies (e.g. sync push).
        self.path_overrides = path_overrides or {}

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return

        max_bytes = self.max_bytes
        override = self.path_overrides.get(scope.get("path", ""))
        # Only requests that look authenticated get the larger limit; the rest fail auth anyway.
        if override is not None and _has_wellformed_bearer(scope):
            max_bytes = override
        for name, value in scope.get("headers", []):
            if name == b"content-length":
                try:
                    declared = int(value)
                except ValueError:
                    declared = -1
                if declared > max_bytes:
                    await _send_413(send)
                    return
                break

        received = 0
        response_started = False
        rejected = False

        async def limited_receive() -> Message:
            # The framework swallows exceptions raised while reading the body, so on
            # overflow we answer 413 ourselves and tell the app the client went away.
            nonlocal received, rejected, response_started
            if rejected:
                return {"type": "http.disconnect"}
            message = await receive()
            if message["type"] == "http.request":
                received += len(message.get("body", b""))
                if received > max_bytes:
                    rejected = True
                    if not response_started:
                        response_started = True
                        await _send_413(send)
                    return {"type": "http.disconnect"}
            return message

        async def guarded_send(message: Message) -> None:
            nonlocal response_started
            if rejected:
                return  # a 413 was already sent; drop whatever the app produces
            if message["type"] == "http.response.start":
                response_started = True
            await send(message)

        await self.app(scope, limited_receive, guarded_send)

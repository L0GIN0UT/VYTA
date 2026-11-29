import json

import httpx
import pytest
import respx

from worker.config import Settings
from worker.vlm_client import VlmBadResponse, VlmClient, VlmUnavailable

URL = "http://vlm.test/v1/chat/completions"
RESULT = '{"dish": "x", "components": [{"name": "a", "grams": 5, "confidence": 0.5}]}'


def _settings(**kw: object) -> Settings:
    return Settings(_env_file=None, vlm_base_url="http://vlm.test/", vlm_model="m", **kw)  # type: ignore[arg-type]


def _ok(content: str = RESULT) -> httpx.Response:
    return httpx.Response(200, json={"choices": [{"message": {"content": content}}]})


@respx.mock
async def test_success_payload() -> None:
    route = respx.post(URL).mock(return_value=_ok())
    async with VlmClient(_settings()) as c:
        text = await c.complete(b"\xff\xd8jpeg", "prompt")
    assert text == RESULT
    body = json.loads(route.calls.last.request.content)
    assert body["model"] == "m"
    assert body["temperature"] == 0
    parts = body["messages"][0]["content"]
    assert parts[0] == {"type": "text", "text": "prompt"}
    assert parts[1]["image_url"]["url"].startswith("data:image/jpeg;base64,")
    assert body["response_format"]["type"] == "json_schema"
    assert "authorization" not in route.calls.last.request.headers


@respx.mock
async def test_json_schema_flag_off_and_api_key() -> None:
    route = respx.post(URL).mock(return_value=_ok())
    async with VlmClient(_settings(vlm_use_json_schema=False, vlm_api_key="k")) as c:
        await c.complete(b"x", "p")
    req = route.calls.last.request
    assert "response_format" not in json.loads(req.content)
    assert req.headers["authorization"] == "Bearer k"


@respx.mock
@pytest.mark.parametrize("status", [500, 503, 429])
async def test_server_error_is_unavailable(status: int) -> None:
    respx.post(URL).mock(return_value=httpx.Response(status))
    async with VlmClient(_settings()) as c:
        with pytest.raises(VlmUnavailable):
            await c.complete(b"x", "p")


@respx.mock
async def test_invalid_json_is_bad_response() -> None:
    respx.post(URL).mock(return_value=httpx.Response(200, text="<html>nope</html>"))
    async with VlmClient(_settings()) as c:
        with pytest.raises(VlmBadResponse):
            await c.complete(b"x", "p")


@respx.mock
async def test_missing_choices_is_bad_response() -> None:
    respx.post(URL).mock(return_value=httpx.Response(200, json={"choices": []}))
    async with VlmClient(_settings()) as c:
        with pytest.raises(VlmBadResponse):
            await c.complete(b"x", "p")


@respx.mock
async def test_client_error_is_bad_response() -> None:
    respx.post(URL).mock(return_value=httpx.Response(400, text="bad"))
    async with VlmClient(_settings()) as c:
        with pytest.raises(VlmBadResponse):
            await c.complete(b"x", "p")


@respx.mock
async def test_timeout_is_unavailable() -> None:
    respx.post(URL).mock(side_effect=httpx.ReadTimeout("slow"))
    async with VlmClient(_settings()) as c:
        with pytest.raises(VlmUnavailable):
            await c.complete(b"x", "p")


@respx.mock
async def test_connect_error_is_unavailable() -> None:
    respx.post(URL).mock(side_effect=httpx.ConnectError("down"))
    async with VlmClient(_settings()) as c:
        with pytest.raises(VlmUnavailable):
            await c.complete(b"x", "p")

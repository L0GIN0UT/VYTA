"""Meta-test: every /v1/admin route needs a token (401) and the admin role (403)."""

import importlib
import pkgutil
import re
import uuid

import httpx
from fastapi import FastAPI
from fastapi.dependencies.models import Dependant
from fastapi.routing import APIRoute
from sqlalchemy import text

import app.api.v1 as v1
from app.api.deps import require_admin

H = dict[str, str]


def _admin_routes(app: FastAPI) -> list[tuple[str, str]]:
    """(method, concrete path) of every /v1/admin operation, read from the OpenAPI schema
    (included routers are not flat in `app.routes`)."""
    found: list[tuple[str, str]] = []
    for template, operations in app.openapi()["paths"].items():
        if template.startswith("/v1/admin/"):
            path = re.sub(r"\{[^}]+\}", str(uuid.uuid4()), template)
            found.extend((method.upper(), path) for method in operations)
    return found


def _calls(dependant: Dependant) -> set[object]:
    found: set[object] = {dependant.call}
    for child in dependant.dependencies:
        found |= _calls(child)
    return found


def test_every_route_of_every_admin_router_depends_on_require_admin() -> None:
    """Walks the router objects (not the OpenAPI schema), so routes with
    `include_in_schema=False` cannot slip through either."""
    checked = 0
    for info in pkgutil.iter_modules(v1.__path__):
        router = getattr(importlib.import_module(f"app.api.v1.{info.name}"), "router", None)
        if router is None or not router.prefix.startswith("/admin"):
            continue
        for route in router.routes:
            assert isinstance(route, APIRoute), (info.name, route)
            assert require_admin in _calls(route.dependant), (info.name, route.path)
            checked += 1
    assert checked >= 13


def test_the_meta_test_sees_the_admin_surface(api_app: FastAPI) -> None:
    # Guards against the walker silently matching nothing.
    routes = _admin_routes(api_app)
    assert ("GET", next(p for m, p in routes if m == "GET" and p.endswith("/invites"))) in routes
    assert any(p.startswith("/v1/admin/foods") and m == "PATCH" for m, p in routes)
    assert any(p.endswith("/disable") for _, p in routes)
    assert len(routes) >= 10


async def test_every_admin_route_rejects_anonymous_and_non_admin_callers(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: H
) -> None:
    for method, path in _admin_routes(api_app):
        anonymous = await api.request(method, path, json={})
        assert anonymous.status_code == 401, (method, path)
        forbidden = await api.request(method, path, json={}, headers=alice_h)
        assert forbidden.status_code == 403, (method, path)


async def test_a_demoted_admin_token_is_not_enough(
    api: httpx.AsyncClient, api_app: FastAPI, admin_h: H
) -> None:
    # The role comes from the DB row: demoting the admin takes effect on the next request.
    async with api_app.state.engine.begin() as conn:
        await conn.execute(text("UPDATE users SET role = 'user'"))
    resp = await api.get("/v1/admin/users", headers=admin_h)
    assert resp.status_code == 403

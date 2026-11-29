from pathlib import Path

import httpx
import pytest
from fastapi import FastAPI
from pydantic import ValidationError

import app.api.v1 as v1
from app.api.deps import require_admin
from app.api.v1 import (
    admin_foods,
    admin_maintenance,
    admin_users,
    admin_worker,
    me_account,
    me_export,
    password_reset,
)
from app.core.errors import (
    CursorReset,
    TemporarilyUnavailable,
    problem,
)
from tests.conftest import TEST_JWT_SECRET, make_settings

ADMIN_ROUTERS = {
    "/v1/admin/foods": admin_foods,
    "/v1/admin/users": admin_users,
    "/v1/admin/worker": admin_worker,
    "/v1/admin/maintenance": admin_maintenance,
}
OTHER_ROUTERS = {"/v1/me": [me_export, me_account], "/v1/auth": [password_reset]}


def test_every_admin_router_requires_admin() -> None:
    for module in ADMIN_ROUTERS.values():
        assert any(d.dependency is require_admin for d in module.router.dependencies), module


def test_all_slice_routers_are_included_in_the_v1_aggregate() -> None:
    # FastAPI keeps included routers by reference, so empty placeholders are still detectable.
    included = {id(getattr(r, "original_router", None)) for r in v1.router.routes}
    expected = [*ADMIN_ROUTERS.values(), me_export, me_account, password_reset]
    for module in expected:
        assert id(module.router) in included, module.__name__


def test_router_prefixes() -> None:
    for prefix, module in ADMIN_ROUTERS.items():
        assert f"/v1{module.router.prefix}" == prefix
    for prefix, modules in OTHER_ROUTERS.items():
        for module in modules:
            assert f"/v1{module.router.prefix}" == prefix


def test_problem_rejects_extra_members_that_override_standard_ones() -> None:
    with pytest.raises(ValueError, match="override"):
        problem(409, "x", "t", **{"type": "other"})


async def test_cursor_reset_reason_reaches_the_problem_body(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    async def boom() -> None:
        raise CursorReset(reason="epoch_changed")

    api_app.add_api_route("/__reset", boom)
    resp = await api.get("/__reset")
    body = resp.json()
    assert resp.status_code == 409
    assert body["code"] == "cursor_reset"
    assert body["reason"] == "epoch_changed"
    assert body["title"] == "Sync cursor must be reset"


async def test_temporarily_unavailable_is_503_with_retry_after(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    async def busy() -> None:
        raise TemporarilyUnavailable(retry_after_s=7)

    api_app.add_api_route("/__busy", busy)
    resp = await api.get("/__busy")
    assert resp.status_code == 503
    assert resp.json()["code"] == "temporarily_unavailable"
    assert resp.headers["retry-after"] == "7"


def test_prod_requires_an_absolute_ledger_dir(tmp_path: Path) -> None:
    url = "postgresql+asyncpg://u:p@localhost/db"
    common = {"ENV": "prod", "OFF_ENABLED": False}
    with pytest.raises(ValidationError, match="absolute"):
        make_settings(url, ACCOUNT_DELETION_LEDGER_DIR="relative/ledger", **common)
    ok = make_settings(url, ACCOUNT_DELETION_LEDGER_DIR=tmp_path / "ledger", **common)
    assert ok.ACCOUNT_DELETION_LEDGER_DIR.is_absolute()


def test_prod_mail_and_pepper_rules() -> None:
    url = "postgresql+asyncpg://u:p@localhost/db"
    prod = {"ENV": "prod", "OFF_ENABLED": False}
    with pytest.raises(ValidationError, match="EMAIL_CODE_PEPPER"):
        make_settings(url, EMAIL_CODE_PEPPER="short", **prod)
    with pytest.raises(ValidationError, match="differ from JWT_SECRET"):
        make_settings(url, EMAIL_CODE_PEPPER=TEST_JWT_SECRET, **prod)
    with pytest.raises(ValidationError, match="MAIL_ENABLED"):
        make_settings(url, MAIL_ENABLED=False, **prod)
    with pytest.raises(ValidationError, match="SMTP_HOST"):
        make_settings(url, SMTP_HOST="", **prod)
    with pytest.raises(ValidationError):
        make_settings(url, SMTP_TLS_MODE="plain", **prod)
    make_settings(url, SMTP_TLS_MODE="implicit", **prod)

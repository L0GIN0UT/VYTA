from fastapi import APIRouter

from app.api.v1 import (
    admin_foods,
    admin_maintenance,
    admin_users,
    admin_worker,
    me_account,
    me_export,
    password_reset,
)


def test_slice_routers_exist_so_slices_do_not_edit_the_aggregator() -> None:
    for module in (
        admin_foods,
        admin_maintenance,
        admin_users,
        admin_worker,
        me_account,
        me_export,
        password_reset,
    ):
        assert isinstance(module.router, APIRouter)

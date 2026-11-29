from fastapi import APIRouter

from app.api.v1 import (
    admin_foods,
    admin_invites,
    admin_maintenance,
    admin_users,
    admin_worker,
    auth,
    foods,
    me,
    me_account,
    me_export,
    password_reset,
    sync,
)

router = APIRouter(prefix="/v1")
router.include_router(auth.router)
router.include_router(password_reset.router)
router.include_router(me.router)
router.include_router(me_export.router)
router.include_router(me_account.router)
router.include_router(admin_invites.router)
router.include_router(admin_foods.router)
router.include_router(admin_users.router)
router.include_router(admin_worker.router)
router.include_router(admin_maintenance.router)
router.include_router(sync.router)
router.include_router(foods.router)

from fastapi import APIRouter

from app.api.v1 import admin_invites, auth, me, sync

router = APIRouter(prefix="/v1")
router.include_router(auth.router)
router.include_router(me.router)
router.include_router(admin_invites.router)
router.include_router(sync.router)

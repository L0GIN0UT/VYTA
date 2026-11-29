from fastapi import APIRouter, Depends

from app.api.deps import require_admin

# The router-level dependency guarantees no route added here can skip the admin check.
router = APIRouter(
    prefix="/admin/maintenance", tags=["admin"], dependencies=[Depends(require_admin)]
)

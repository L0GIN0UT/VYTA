from fastapi import APIRouter

from app.api.deps import CurrentUser
from app.schemas.auth import MeOut

router = APIRouter(tags=["me"])


@router.get("/me")
async def me(user: CurrentUser) -> MeOut:
    return MeOut(id=user.id, email=user.email, role=user.role.value, created_at=user.created_at)

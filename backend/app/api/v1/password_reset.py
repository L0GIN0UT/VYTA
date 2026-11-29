from fastapi import APIRouter

# Public (unauthenticated) endpoints: the reset code is the credential.
router = APIRouter(prefix="/auth", tags=["auth"])

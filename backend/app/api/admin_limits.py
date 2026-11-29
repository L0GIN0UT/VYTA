"""Per-admin rate limits for /v1/admin/* (docs/api/admin.md).

Keyed on the authenticated admin id, never on client input. They depend on `require_admin`, so
anonymous and non-admin callers are rejected (401/403) before they can fill a bucket.
"""

from app.api.deps import AdminUser, RateLimiterDep, SettingsDep
from app.core.errors import RateLimited


async def admin_rate_limit(
    admin: AdminUser, limiter: RateLimiterDep, settings: SettingsDep
) -> None:
    result = await limiter.hit(
        f"admin:{admin.id}", limit=settings.ADMIN_RATE_LIMIT, window_s=settings.ADMIN_RATE_WINDOW_S
    )
    if not result.allowed:
        raise RateLimited(result.retry_after_s)


async def admin_status_change_rate_limit(
    admin: AdminUser, limiter: RateLimiterDep, settings: SettingsDep
) -> None:
    result = await limiter.hit(
        f"admin-status:{admin.id}",
        limit=settings.ADMIN_STATUS_CHANGE_RATE_LIMIT,
        window_s=settings.ADMIN_RATE_WINDOW_S,
    )
    if not result.allowed:
        raise RateLimited(result.retry_after_s)

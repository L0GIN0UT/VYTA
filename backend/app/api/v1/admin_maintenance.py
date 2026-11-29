from datetime import datetime

from fastapi import APIRouter, Depends
from pydantic import BaseModel
from sqlalchemy import func, select, text

from app.api.admin_limits import admin_rate_limit
from app.api.deps import SessionDep, require_admin
from app.models import JobRun, PendingFileDeletion
from app.services.file_deletions import MAX_ATTEMPTS

# The router-level dependency guarantees no route added here can skip the admin check.
router = APIRouter(
    prefix="/admin/maintenance",
    tags=["admin"],
    dependencies=[Depends(require_admin), Depends(admin_rate_limit)],
)


class JobRunOut(BaseModel):
    name: str
    status: str | None
    last_started_at: datetime | None
    last_finished_at: datetime | None
    last_success_at: datetime | None
    last_rows: int | None
    # Exception class name only.
    last_error: str | None


class MaintenanceOut(BaseModel):
    jobs: list[JobRunOut]
    pending_file_deletions: int
    # Gave up after MAX_ATTEMPTS failures: needs an operator.
    dead_file_deletions: int
    # Databases left by backup/restore.sh; they hold deleted users' data and must be dropped
    # within 24 hours (docs/ops/backup-restore.md).
    pre_restore_databases: list[str]


@router.get("")
async def maintenance_status(session: SessionDep) -> MaintenanceOut:
    runs = (await session.scalars(select(JobRun).order_by(JobRun.name))).all()
    pending = await session.scalar(
        select(func.count())
        .select_from(PendingFileDeletion)
        .where(PendingFileDeletion.attempts < MAX_ATTEMPTS)
    )
    dead = await session.scalar(
        select(func.count())
        .select_from(PendingFileDeletion)
        .where(PendingFileDeletion.attempts >= MAX_ATTEMPTS)
    )
    leftovers = (
        await session.scalars(
            text(
                "SELECT datname FROM pg_database "
                "WHERE position(current_database() || '_pre_restore_' IN datname) = 1 "
                "ORDER BY datname"
            )
        )
    ).all()
    return MaintenanceOut(
        jobs=[
            JobRunOut(
                name=run.name,
                status=run.last_status,
                last_started_at=run.last_started_at,
                last_finished_at=run.last_finished_at,
                last_success_at=run.last_success_at,
                last_rows=run.last_rows,
                last_error=run.last_error,
            )
            for run in runs
        ],
        pending_file_deletions=pending or 0,
        dead_file_deletions=dead or 0,
        pre_restore_databases=list(leftovers),
    )

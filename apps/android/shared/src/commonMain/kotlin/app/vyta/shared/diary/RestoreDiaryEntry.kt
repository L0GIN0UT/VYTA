package app.vyta.shared.diary

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.IdGenerator
import app.vyta.shared.common.notFound

/** Deletes an entry like [DeleteDiaryEntry] and hands back what was removed, so the caller can offer an undo. */
class RemoveDiaryEntry(
    private val diary: DiaryRepository,
) {
    suspend operator fun invoke(id: String): DomainResult<DiaryEntry> {
        val entry = diary.get(id) ?: return notFound("diary_entry", id)
        return if (diary.delete(id)) DomainResult.Success(entry) else notFound("diary_entry", id)
    }
}

/**
 * Undo of a delete. The deleted id is a tombstone and tombstones are sticky (sync would reject a revived id), so
 * the entry comes back as a NEW row with the same content and the original `createdAt`, which keeps its place in
 * the meal. The caller must use the returned entry's id from then on.
 *
 * The meal slot is deliberately not checked: the entry was shown, so it exists; a slot that is only known to the
 * server (not pulled yet) or hidden later must not make the undo fail.
 */
class RestoreDiaryEntry(
    private val diary: DiaryRepository,
    private val ids: IdGenerator,
    private val clock: AppClock,
) {
    suspend operator fun invoke(deleted: DiaryEntry): DomainResult<DiaryEntry> {
        val restored = deleted.copy(id = ids.newId(), updatedAt = maxOf(clock.nowMillis(), deleted.createdAt))
        diary.insert(listOf(restored))
        return DomainResult.Success(restored)
    }
}

/** Undo of one specific water entry (the glass just added), not "the latest of the day". */
class RemoveWater(
    private val diary: DiaryRepository,
) {
    suspend operator fun invoke(id: String): DomainResult<Unit> =
        when (diary.removeWater(id)) {
            is WaterRemoval.Removed, WaterRemoval.AlreadyGone -> DomainResult.Success(Unit)
            WaterRemoval.Missing -> notFound("water_entry", id)
        }
}

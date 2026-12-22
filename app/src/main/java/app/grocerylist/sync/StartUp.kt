package app.grocerylist.sync

import kotlinx.coroutines.CancellationException

/** One step of the app start. [run] gets the phone's own relays. */
class StartStep(val name: String, val run: suspend (ownRelays: List<String>) -> Unit)

/** The four steps in their fixed order: move-out deletion and cleanup, move-in resume, pending joins. */
fun startSteps(moveOut: MoveOut, moveIn: MoveIn, join: Join): List<StartStep> = listOf(
    StartStep("move-out deletion") { moveOut.completeDeletion() },
    StartStep("move-out cleanup") { moveOut.finishCleanup() },
    StartStep("move-in resume") { moveIn.resume(it) },
    StartStep("pending joins") { r -> for (id in join.pending()) join.check(id, r) },
)

/**
 * The one call at app start; safe to call twice. Runs [steps] in order, then the schedule (on while a list is shared).
 * A step that throws (no network, a damaged key file) does not stop the later steps; its name is returned. Every step is
 * idempotent, so the next start repeats what is left.
 */
class StartUp(
    private val steps: List<StartStep>,
    private val shared: suspend () -> Boolean,
) {
    suspend fun run(ownRelays: List<String>, schedule: (shared: Boolean) -> Unit): List<String> {
        val failed = steps.mapNotNull { step ->
            try {
                step.run(ownRelays)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                step.name
            }
        }
        schedule(shared())
        return failed
    }
}

package com.colonystories.desktop.saves

import com.colonystories.desktop.game.ColonySession
import com.colonystories.desktop.saves.ColonySaveWriter.Destination
import com.colonystories.persistence.h2.H2SaveRepository
import com.colonystories.persistence.h2.content.H2InitialContent
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases
import com.colonystories.usecases.colonies.Colonies
import com.colonystories.usecases.economy.ReadEconomy
import com.colonystories.usecases.playback.Playback
import com.colonystories.usecases.saves.SaveException
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

internal class ColonySaveWriterTest {
    @TempDir lateinit var directory: Path

    private val repository = H2SaveRepository()
    private val useCases = UseCases().apply {
        Colonies.register(this, repository, H2InitialContent)
        Playback.register(this)
    }

    @Test
    fun closingDuringAManualSaveWaitsForTheSameCheckpoint() {
        val founding = Colonies.Founding("Bosque", 42, directory)
        val colony = useCases.execute(Colonies.CREATE, founding)
        val duplicate = useCases.execute(Colonies.CREATE, founding)
        assertNotEquals(colony.file, duplicate.file)
        val world = colony.world
        assertTrue(world.colony().markTree(Cell(26, 32), true))
        useCases.execute(Playback.START_SESSION, Unit)
        useCases.execute(Playback.TOGGLE_PAUSE, Unit)
        useCases.execute(Playback.ADVANCE_FRAME, Playback.Frame(world, 2f))
        val checkpoint = world.snapshot()
        assertTrue(checkpoint.colony!!.colonists.any { it.job.action != Action.IDLE })

        val renderThread = Thread.currentThread()
        val writing = CountDownLatch(1)
        val allowCommit = CountDownLatch(1)
        val writes = AtomicInteger()
        ColonySaveWriter { request ->
            writing.countDown()
            check(Thread.currentThread() != renderThread)
            check(allowCommit.await(10, TimeUnit.SECONDS))
            writes.incrementAndGet()
            useCases.execute(Colonies.SAVE, request)
        }.use { writer ->
            try {
                assertTrue(writer.request(Destination.PAUSE_MENU) {
                    assertSame(renderThread, Thread.currentThread())
                    useCases.execute(Playback.PAUSE, Unit)
                    Colonies.SaveRequest(colony.file, world.snapshot())
                })
                assertTrue(writing.await(5, TimeUnit.SECONDS))
                repeat(3) {
                    assertFalse(writer.request(Destination.QUIT) { error("Captured again") })
                }
                assertNull(writer.poll())
                assertTrue(repository.colonies(directory).isEmpty())
                assertEquals(0, useCases.execute(Playback.ADVANCE_FRAME, Playback.Frame(world, 2f)))
                allowCommit.countDown()
                assertEquals(
                    ColonySaveWriter.Completion(Destination.QUIT, null),
                    awaitCompletion(writer::poll),
                )
                assertEquals(1, writes.get())
                assertNull(writer.poll())

                val reopened = useCases.execute(Colonies.OPEN, colony.file)
                useCases.execute(Playback.START_SESSION, Unit)
                assertTrue(useCases.execute(Playback.STATUS, Unit).paused)
                assertEquals(checkpoint, reopened.snapshot())
            } finally {
                allowCommit.countDown()
            }
        }
    }

    @Test
    fun aFailedCloseKeepsTheConfirmedSaveAndAllowsRetry() {
        val colony = useCases.execute(Colonies.CREATE, Colonies.Founding("Bosque", 42, directory))
        val previous = colony.world.snapshot()
        useCases.execute(Colonies.SAVE, Colonies.SaveRequest(colony.file, previous))
        val saved = repository.colonies(directory).single()
        val failure = SaveException("Escritura interrumpida")
        val attempts = AtomicInteger()
        val sessionCases = UseCases().apply {
            register(Colonies.SNAPSHOT, WorldState::snapshot)
            ReadEconomy.register(this)
            Playback.register(this)
            register(Colonies.SAVE) { request ->
                if (attempts.incrementAndGet() == 1) throw failure
                repository.save(request.file, request.snapshot)
            }
        }
        ColonySession(colony.world, colony.file, sessionCases, fresh = false).use { session ->
            assertFalse(session.dirty)
            assertFalse(session.advance(.6f))
            session.togglePause()
            assertTrue(session.advance(.6f))
            val checkpoint = session.view.snapshot
            assertEquals(previous.tick + 3, checkpoint.tick)
            assertTrue(session.dirty)

            assertTrue(session.requestSave(Destination.QUIT))
            assertEquals(
                ColonySaveWriter.Completion(Destination.QUIT, failure),
                awaitCompletion(session::pollSave),
            )
            assertTrue(session.dirty)
            assertTrue(session.playbackStatus().paused)
            assertEquals(previous, repository.load(colony.file))
            assertEquals(saved, repository.colonies(directory).single())

            assertTrue(session.requestSave(Destination.QUIT))
            assertEquals(
                ColonySaveWriter.Completion(Destination.QUIT, null),
                awaitCompletion(session::pollSave),
            )
            assertFalse(session.dirty)
            assertEquals(checkpoint, repository.load(colony.file))
            val updated = repository.colonies(directory).single()
            assertEquals(saved.file, updated.file)
            assertTrue(updated.savedAt.isAfter(saved.savedAt))
        }
    }

    private fun awaitCompletion(poll: () -> ColonySaveWriter.Completion?): ColonySaveWriter.Completion {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            poll()?.let { return it }
            Thread.sleep(10)
        }
        error("Save did not complete")
    }
}

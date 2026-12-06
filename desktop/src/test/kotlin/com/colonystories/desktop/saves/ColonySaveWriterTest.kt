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
import com.colonystories.usecases.economy.Designations
import com.colonystories.usecases.economy.Designations.Area
import com.colonystories.usecases.economy.Designations.AreaRequest
import com.colonystories.usecases.economy.ReadEconomy
import com.colonystories.usecases.playback.Playback
import com.colonystories.usecases.saves.SaveException
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.AutoClose
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

internal class ColonySaveWriterTest {
    @TempDir lateinit var directory: Path

    private val repository = H2SaveRepository()
    private val useCases = UseCases().apply {
        Colonies.register(this, repository, H2InitialContent)
        Designations.register(this)
        ReadEconomy.register(this)
    }

    @AutoClose
    private lateinit var colony: Colonies.ActiveColony

    @Test
    fun closingDuringAManualSaveWaitsForTheSameCheckpoint() {
        val founding = Colonies.Founding("Bosque", 42, directory)
        colony = useCases.execute(Colonies.CREATE, founding)
        useCases.execute(Colonies.CREATE, founding).use { duplicate ->
            assertNotEquals(colony.edit.file, duplicate.edit.file)
        }
        val world = colony.world
        assertTrue(world.colony().markTree(Cell(26, 32), true))
        val playback = Playback()
        playback.togglePause()
        world.advanceTicks(playback.ticksFor(2f).toLong())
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
                assertTrue(writer.request(Destination.PAUSE_MENU, 1) {
                    assertSame(renderThread, Thread.currentThread())
                    playback.pause()
                    Colonies.SaveRequest(colony.edit, world.snapshot())
                })
                assertTrue(writing.await(5, TimeUnit.SECONDS))
                repeat(3) {
                    assertFalse(writer.request(Destination.QUIT, 1) { error("Captured again") })
                }
                assertNull(writer.poll())
                assertTrue(repository.colonies(directory).isEmpty())
                assertEquals(0, playback.ticksFor(2f))
                allowCommit.countDown()
                assertEquals(
                    ColonySaveWriter.Completion(1, Destination.QUIT, null),
                    awaitCompletion(writer::poll),
                )
                assertEquals(1, writes.get())
                assertNull(writer.poll())

                colony.close()
                val reopened = useCases.execute(Colonies.OPEN, colony.edit.file)
                ColonySession(reopened, useCases, fresh = false).use { session ->
                    assertTrue(session.playbackStatus().paused)
                    assertEquals(checkpoint, session.view.snapshot)
                }
            } finally {
                allowCommit.countDown()
            }
        }
    }

    @Test
    fun aFailedCloseKeepsTheConfirmedSaveAndAllowsRetry() {
        colony = useCases.execute(Colonies.CREATE, Colonies.Founding("Bosque", 42, directory))
        val file = colony.edit.file
        val previous = colony.world.snapshot()
        useCases.execute(Colonies.SAVE, Colonies.SaveRequest(colony.edit, previous))
        val saved = repository.colonies(directory).single()
        val failure = SaveException("Escritura interrumpida")
        val attempts = AtomicInteger()
        val sessionCases = UseCases().apply {
            register(Colonies.SNAPSHOT, WorldState::snapshot)
            ReadEconomy.register(this)
            register(Colonies.SAVE) { request ->
                if (attempts.incrementAndGet() == 1) throw failure
                request.edit.save(request.snapshot)
            }
        }
        val savedCheckpoint = ColonySession(colony, sessionCases, fresh = false).use { session ->
            assertFalse(session.dirty)
            assertFalse(session.advance(.6f))
            session.togglePause()
            assertTrue(session.advance(.6f))
            val checkpoint = session.view.snapshot
            assertEquals(previous.tick + 3, checkpoint.tick)
            assertTrue(session.dirty)

            assertTrue(session.requestSave(Destination.QUIT))
            assertEquals(
                ColonySaveWriter.Completion(1, Destination.QUIT, failure),
                awaitCompletion(session::pollSave),
            )
            assertTrue(session.dirty)
            assertTrue(session.playbackStatus().paused)
            assertThrows(SaveException::class.java) { repository.openForEditing(file).close() }
            assertEquals(previous, repository.load(file))
            assertEquals(saved, repository.colonies(directory).single())

            assertTrue(session.requestSave(Destination.QUIT))
            assertEquals(
                ColonySaveWriter.Completion(1, Destination.QUIT, null),
                awaitCompletion(session::pollSave),
            )
            assertFalse(session.dirty)
            assertEquals(checkpoint, repository.load(file))
            val updated = repository.colonies(directory).single()
            assertEquals(saved.file, updated.file)
            assertTrue(updated.savedAt.isAfter(saved.savedAt))
            checkpoint
        }
        useCases.execute(Colonies.OPEN, file).use { reopened ->
            assertEquals(savedCheckpoint, reopened.world.snapshot())
        }
    }

    @Test
    fun aRejectedRecoveryReleasesTheEditSession() {
        val file = directory.resolve("tecnica.mv.db")
        val technical = WorldState.create("Escenario técnico", 16, 16, 42).snapshot()
        repository.save(file, technical)

        val failure = assertThrows(SaveException::class.java) { useCases.execute(Colonies.OPEN, file).close() }
        assertEquals("Esta partida es un escenario técnico.", failure.message)
        repository.openForEditing(file).use { assertEquals(technical, it.load()) }
    }

    @Test
    fun savesOnFoundingAndPausedOrdersThenAtExactTickIntervals() {
        colony = useCases.execute(Colonies.CREATE, Colonies.Founding("Bosque", 42, directory))
        val file = colony.edit.file
        ColonySession(colony, useCases, fresh = true, autosaveTicks = 4).use { session ->
            assertEquals(ColonySaveWriter.Completion(0, null, null), awaitCompletion(session::pollSave))
            val initial = repository.load(file)
            assertEquals(session.view.snapshot, initial)

            val tree = initial.colony!!.trees.keys.first()
            val area = Area(tree, tree, initial.map)
            assertTrue(session.order(Designations.MARK_TREES) { AreaRequest(it, area) }.changed())
            assertEquals(ColonySaveWriter.Completion(1, null, null), awaitCompletion(session::pollSave))
            val marked = repository.load(file)
            assertEquals(initial.tick, marked.tick)
            assertEquals(session.view.snapshot, marked)

            session.togglePause()
            assertTrue(session.advance(.6f))
            assertEquals(3, session.view.snapshot.tick)
            assertEquals(marked, repository.load(file))
            assertTrue(session.dirty)

            assertTrue(session.advance(.4f))
            assertEquals(ColonySaveWriter.Completion(3, null, null), awaitCompletion(session::pollSave))
            assertEquals(4, repository.load(file).tick)
            assertEquals(5, session.view.snapshot.tick)
            assertTrue(session.dirty)

            assertTrue(session.requestSave(Destination.QUIT))
            assertEquals(ColonySaveWriter.Completion(4, Destination.QUIT, null), awaitCompletion(session::pollSave))
            assertEquals(session.view.snapshot, repository.load(file))
            assertFalse(session.dirty)
        }
    }

    @Test
    fun ordersWhileRunningJoinTheNextCheckpoint() {
        colony = useCases.execute(Colonies.CREATE, Colonies.Founding("Bosque", 42, directory))
        val file = colony.edit.file
        ColonySession(colony, useCases, fresh = true, autosaveTicks = 2).use { session ->
            awaitCompletion(session::pollSave)
            val initial = session.view.snapshot
            val tree = initial.colony!!.trees.keys.first()
            val area = Area(tree, tree, initial.map)

            session.togglePause()
            assertTrue(session.order(Designations.MARK_TREES) { AreaRequest(it, area) }.changed())
            assertEquals(initial, repository.load(file))
            assertTrue(session.advance(.4f))
            assertEquals(ColonySaveWriter.Completion(2, null, null), awaitCompletion(session::pollSave))

            val saved = repository.load(file)
            assertEquals(2, saved.tick)
            assertTrue(saved.colony!!.trees.getValue(tree).marked)
        }
    }

    @Test
    fun closingWaitsForTheLatestChangeWhenAnAutomaticWriteIsInFlight() {
        colony = useCases.execute(Colonies.CREATE, Colonies.Founding("Bosque", 42, directory))
        val started = CountDownLatch(1)
        val allowCommit = CountDownLatch(1)
        val savedTicks = mutableListOf<Long>()
        ColonySaveWriter { request ->
            started.countDown()
            check(allowCommit.await(5, TimeUnit.SECONDS))
            request.edit.save(request.snapshot)
            savedTicks.add(request.snapshot.tick)
        }.use { writer ->
            fun request(): Colonies.SaveRequest = Colonies.SaveRequest(colony.edit, colony.world.snapshot())

            try {
                writer.enqueue(0, request())
                assertTrue(started.await(5, TimeUnit.SECONDS))
                colony.world.advanceTicks(1)
                writer.enqueue(1, request())
                colony.world.advanceTicks(1)
                writer.enqueue(2, request())
                assertTrue(writer.request(Destination.QUIT, 2) { error("The closing state was already queued") })

                allowCommit.countDown()
                assertEquals(ColonySaveWriter.Completion(0, null, null), awaitCompletion(writer::poll))
                assertEquals(ColonySaveWriter.Completion(2, Destination.QUIT, null), awaitCompletion(writer::poll))
                assertEquals(listOf(0L, 2L), savedTicks)
                assertEquals(colony.world.snapshot(), repository.load(colony.edit.file))
            } finally {
                allowCommit.countDown()
            }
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

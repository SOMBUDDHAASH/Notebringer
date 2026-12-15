package com.notebringer.app.data.backup

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class VaultMutationCoordinatorTest {

    @Test
    fun `nested write lock reenters cleanly and exclusive lock drains writers before running`() = runBlocking {
        val coordinator = VaultMutationCoordinator()
        val writerEntered = CompletableDeferred<Unit>()
        val writerCanFinish = CompletableDeferred<Unit>()
        val writerFinished = AtomicBoolean(false)
        val exclusiveEnteredAfterWriterDone = AtomicBoolean(false)

        val writerJob = async {
            coordinator.withVaultWriteLock {
                writerEntered.complete(Unit)
                writerCanFinish.await()
                // Re-entrant nested write lock must never deadlock even if exclusive backup is queued
                coordinator.withVaultWriteLock {
                    "nested-ok"
                }.also {
                    writerFinished.set(true)
                }
            }
        }

        writerEntered.await()

        val exclusiveJob = async {
            coordinator.withExclusiveBackupLock {
                exclusiveEnteredAfterWriterDone.set(writerFinished.get())
                "backup-ok"
            }
        }

        // Let queued writer also wait until backup completes
        writerCanFinish.complete(Unit)
        assertEquals("nested-ok", writerJob.await())
        assertEquals("backup-ok", exclusiveJob.await())
        assertTrue(exclusiveEnteredAfterWriterDone.get())
    }

    @Test
    fun `exclusive backup lock releases gate cleanly even when backup block throws`() = runBlocking {
        val coordinator = VaultMutationCoordinator()

        val failed = runCatching {
            coordinator.withExclusiveBackupLock<Unit> {
                error("disk full")
            }
        }
        assertTrue(failed.isFailure)

        val subsequentWrite = coordinator.withVaultWriteLock { 42 }
        assertEquals(42, subsequentWrite)
    }
}

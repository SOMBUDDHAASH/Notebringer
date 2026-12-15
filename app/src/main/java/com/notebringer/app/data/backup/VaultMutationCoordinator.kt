package com.notebringer.app.data.backup

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * Reader/writer barrier coordinating normal vault mutations (strokes, blocks, media, PDFs,
 * tree/revision DB writes) against exclusive full-vault backup, folder-sync, and restore snapshots
 * so exported archives never mix a database checkpoint with mid-flight file writes.
 *
 * Uses [CoroutineContext.Element] markers so nested suspend calls on the same coroutine are
 * safely re-entrant even when an exclusive backup is queued behind an in-flight writer.
 */
@Singleton
class VaultMutationCoordinator @Inject constructor() {

    private object WritePermitElement : CoroutineContext.Element {
        override val key: CoroutineContext.Key<WritePermitElement> = Key

        object Key : CoroutineContext.Key<WritePermitElement>
    }

    private object ExclusiveBackupElement : CoroutineContext.Element {
        override val key: CoroutineContext.Key<ExclusiveBackupElement> = Key

        object Key : CoroutineContext.Key<ExclusiveBackupElement>
    }

    private val stateMutex = Mutex()
    private val exclusiveBackupMutex = Mutex()

    private var activeWriters = 0
    private var exclusivePendingOrActive = false
    private var writersDrainedSignal: CompletableDeferred<Unit>? = null
    private var exclusiveDoneSignal: CompletableDeferred<Unit>? = null

    suspend fun <T> withVaultWriteLock(block: suspend () -> T): T {
        if (coroutineContext[WritePermitElement.Key] != null ||
            coroutineContext[ExclusiveBackupElement.Key] != null
        ) {
            return block()
        }

        while (true) {
            val waitSignal = stateMutex.withLock {
                if (!exclusivePendingOrActive) {
                    activeWriters++
                    null
                } else {
                    exclusiveDoneSignal
                }
            }
            if (waitSignal != null) {
                waitSignal.await()
            } else {
                break
            }
        }
        return try {
            withContext(WritePermitElement) {
                block()
            }
        } finally {
            withContext(NonCancellable) {
                stateMutex.withLock {
                    activeWriters = (activeWriters - 1).coerceAtLeast(0)
                    if (activeWriters == 0) {
                        writersDrainedSignal?.complete(Unit)
                        writersDrainedSignal = null
                    }
                }
            }
        }
    }

    suspend fun <T> withExclusiveBackupLock(block: suspend () -> T): T {
        if (coroutineContext[ExclusiveBackupElement.Key] != null) {
            return block()
        }
        return exclusiveBackupMutex.withLock {
            stateMutex.withLock {
                exclusivePendingOrActive = true
                if (exclusiveDoneSignal == null || exclusiveDoneSignal?.isCompleted == true) {
                    exclusiveDoneSignal = CompletableDeferred()
                }
            }
            try {
                while (true) {
                    val waitSignal = stateMutex.withLock {
                        if (activeWriters == 0) {
                            null
                        } else {
                            writersDrainedSignal ?: CompletableDeferred<Unit>().also {
                                writersDrainedSignal = it
                            }
                        }
                    }
                    if (waitSignal != null) {
                        waitSignal.await()
                    } else {
                        break
                    }
                }
                withContext(ExclusiveBackupElement) {
                    block()
                }
            } finally {
                withContext(NonCancellable) {
                    stateMutex.withLock {
                        exclusivePendingOrActive = false
                        val sig = exclusiveDoneSignal
                        exclusiveDoneSignal = null
                        sig?.complete(Unit)
                    }
                }
            }
        }
    }
}

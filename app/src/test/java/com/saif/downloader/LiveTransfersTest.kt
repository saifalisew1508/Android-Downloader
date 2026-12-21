package com.saif.downloader

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class LiveTransfersTest {
    @Test fun pauseBlocksOnlyTheSelectedReaderUntilResume()=runBlocking {
        LiveTransfers.hold(-11L)
        try {
            val first=async(start=CoroutineStart.UNDISPATCHED){ LiveTransfers.beforeRead(-11L) }
            assertFalse(first.isCompleted)
            withTimeout(1000){LiveTransfers.beforeRead(-12L)}
            LiveTransfers.release(-11L)
            withTimeout(2000){ first.await() }
            assertTrue(first.isCompleted)
        } finally { LiveTransfers.release(-11L) }
    }

    @Test fun heldReaderCanBeCancelled()=runBlocking {
        LiveTransfers.hold(-21L)
        try {
            val reader=launch(start=CoroutineStart.UNDISPATCHED){LiveTransfers.beforeRead(-21L)}
            withTimeout(1000){reader.cancelAndJoin()}
            assertTrue(reader.isCancelled)
        } finally { LiveTransfers.release(-21L) }
    }
}

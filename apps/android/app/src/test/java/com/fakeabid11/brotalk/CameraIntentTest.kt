package com.fakeabid11.brotalk

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CameraIntentTest {
    @Test fun oldEnableCompletionAppliesNewCameraOffIntent() = runTest {
        var desired=true
        var capturing=false
        val release=CompletableDeferred<Unit>()
        val requests=mutableListOf<Boolean>()
        val job=launch {reconcileCameraIntent({true},{desired}) {enabled->
            requests+=enabled
            if(enabled)release.await()
            capturing=enabled
        }}
        runCurrent()
        desired=false
        release.complete(Unit)
        job.join()
        assertEquals(listOf(true,false),requests)
        assertFalse(capturing)
        assertFalse(desired)
    }

    @Test fun obsoleteRoomDoesNotReopenCameraAfterCompletion() = runTest {
        var current=true
        var desired=false
        var requests=0
        val release=CompletableDeferred<Unit>()
        val job=launch {reconcileCameraIntent({current},{desired}) {requests++;release.await()}}
        runCurrent()
        current=false;desired=true
        release.complete(Unit)
        job.join()
        assertEquals(1,requests)
    }
}

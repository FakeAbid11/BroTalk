package com.fakeabid11.brotalk

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RealtimeConnectionTest {
    private class FakeSocket : RealtimeSocket {
        override val incoming = Channel<RealtimeSocketEvent>(Channel.UNLIMITED)
        val commands = mutableListOf<RealtimeCommand>()
        var closed = false
        override fun send(command: RealtimeCommand): Boolean { commands += command; return true }
        override fun close() { closed = true; incoming.close() }
        fun receive(event: RealtimeSocketEvent) { check(incoming.trySend(event).isSuccess) }
    }

    private class Fixture(val scope: TestScope) {
        var session: RealtimeSession? = RealtimeSession("owner", 1, "token-1")
        val sockets = mutableListOf<FakeSocket>()
        val events = mutableListOf<RealtimeEvent>()
        val connection = RealtimeConnection(
            session = { session },
            connect = { FakeSocket().also(sockets::add) },
            nowMillis = { scope.testScheduler.currentTime },
        )
        val job = scope.backgroundScope.launch { connection.events().collect { events += it } }

        fun open(): FakeSocket {
            scope.runCurrent()
            return sockets.last().also { it.receive(RealtimeSocketEvent.Opened); scope.runCurrent() }
        }
        fun subscribe(socket: FakeSocket = open()) {
            val join = socket.commands.filterIsInstance<RealtimeCommand.Join>().single()
            socket.receive(RealtimeSocketEvent.Reply(join.ref, true))
            scope.runCurrent()
        }
        fun advance(millis: Long) { scope.advanceTimeBy(millis); scope.runCurrent() }
    }

    @Test fun onlyAcknowledgedSubscriptionDeliversChanges() = runTest {
        val f = Fixture(this)
        val socket = f.open()
        socket.receive(RealtimeSocketEvent.Changed("calls"))
        runCurrent()
        assertTrue(f.events.isEmpty())
        f.subscribe(socket)
        socket.receive(RealtimeSocketEvent.Changed("calls"))
        socket.receive(RealtimeSocketEvent.Changed("messages"))
        runCurrent()
        assertEquals(listOf(RealtimeEvent.Subscribed, RealtimeEvent.Changed("calls"), RealtimeEvent.Changed("messages")), f.events)
        f.job.cancelAndJoin()
        assertTrue(socket.closed)
    }

    @Test fun rejectedJoinsBackOffAndSuccessfulSubscriptionResetsDelay() = runTest {
        val f = Fixture(this)
        for (backoff in listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L, 15_000L)) {
            val socket = f.open()
            socket.receive(RealtimeSocketEvent.Reply(socket.commands.single().ref, false))
            runCurrent()
            assertTrue(socket.closed)
            val count = f.sockets.size
            f.advance(backoff - 1)
            assertEquals(count, f.sockets.size)
            f.advance(1)
            assertEquals(count + 1, f.sockets.size)
        }
        val socket = f.open()
        f.subscribe(socket)
        socket.receive(RealtimeSocketEvent.Failed)
        runCurrent()
        val count = f.sockets.size
        f.advance(1_000)
        assertEquals(count + 1, f.sockets.size)
    }

    @Test fun silentJoinAndNormalServerCloseBothReconnect() = runTest {
        val f = Fixture(this)
        val socket = f.open()
        f.advance(9_999)
        assertFalse(socket.closed)
        f.advance(1)
        assertTrue(socket.closed)
        assertEquals(listOf(RealtimeEvent.Disconnected), f.events)
        f.advance(1_000)
        val next = f.open()
        f.subscribe(next)
        // A normal channel/socket close must recover just like a network failure.
        next.incoming.close()
        runCurrent()
        assertTrue(next.closed)
        val count = f.sockets.size
        f.advance(1_000)
        assertEquals(count + 1, f.sockets.size)
    }

    @Test fun missingHeartbeatResponseReconnectsAndOtherRepliesCannotAcknowledgeIt() = runTest {
        val f = Fixture(this)
        val socket = f.open()
        f.subscribe(socket)
        f.advance(25_000)
        assertEquals(1, socket.commands.filterIsInstance<RealtimeCommand.Heartbeat>().size)
        socket.receive(RealtimeSocketEvent.Reply("unrelated-token-ref", true))
        runCurrent()
        f.advance(9_999)
        assertFalse(socket.closed)
        f.advance(1)
        assertTrue(socket.closed)
        f.advance(1_000)
        assertEquals(2, f.sockets.size)
    }

    @Test fun acknowledgedHeartbeatKeepsConnectionAndFreshTokenIsSentWithoutReconnect() = runTest {
        val f = Fixture(this)
        val socket = f.open()
        f.subscribe(socket)
        f.session = f.session!!.copy(token = "token-2")
        f.advance(500)
        assertEquals("token-2", socket.commands.filterIsInstance<RealtimeCommand.Token>().single().token)
        f.advance(24_500)
        val heartbeat = socket.commands.filterIsInstance<RealtimeCommand.Heartbeat>().single()
        socket.receive(RealtimeSocketEvent.Reply(heartbeat.ref, true))
        runCurrent()
        f.advance(10_000)
        assertFalse(socket.closed)
        assertEquals(1, f.sockets.size)
        socket.receive(RealtimeSocketEvent.Failed)
        runCurrent()
        f.advance(1_000)
        val next = f.open()
        assertEquals("token-2", next.commands.filterIsInstance<RealtimeCommand.Join>().single().token)
    }

    @Test fun cancellationDuringRetryAndSessionReplacementCannotReconnect() = runTest {
        val f = Fixture(this)
        val socket = f.open()
        socket.receive(RealtimeSocketEvent.Failed)
        runCurrent()
        f.job.cancelAndJoin()
        f.advance(30_000)
        assertEquals(1, f.sockets.size)

        val replaced = Fixture(this)
        val other = replaced.open()
        replaced.subscribe(other)
        replaced.session = RealtimeSession("new-owner", 2, "new-token")
        replaced.advance(500)
        assertTrue(other.closed)
        replaced.advance(30_000)
        assertEquals(1, replaced.sockets.size)
        assertTrue(replaced.job.isCompleted)
    }
}

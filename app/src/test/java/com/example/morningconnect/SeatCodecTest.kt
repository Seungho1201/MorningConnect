package com.example.morningconnect

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// BLE 광고에 담는 메시지: 되돌렸을 때 같은 값, 광고 한 개(24바이트)에 들어감, 잘못된 바이트는 무시
class SeatCodecTest {
    private val look = Look.DEFAULT.with("상의", Item(11, "티셔츠")).with("가방", Item(5, "에코백")).with("모자", Item(3, "버킷햇"))
    private val peer = Peer(look, 41, 43, device = 7)

    private fun roundTrip(m: SeatMsg): SeatMsg {
        val bytes = SeatCodec.encode(m)
        assertTrue("${bytes.size} bytes", bytes.size <= SeatCodec.MAX)
        return SeatCodec.decode(bytes)!!
    }

    @Test
    fun offer_carriesSeatAndTags() {
        // 내 자리: 좌석 번호 + 한 줄 룩 태그가 레거시 광고 한 개에 들어감
        val seat = SeatLocation(Side.RIGHT, 2)
        val tags = setOf(LookTag.BACKPACK, LookTag.UMBRELLA)
        val m = roundTrip(SeatMsg.Offer(3, 4, 5, peer, seat.code, LookTag.toBits(tags))) as SeatMsg.Offer
        assertEquals(seat, SeatLocation.fromCode(m.seat))
        assertEquals(tags, LookTag.fromBits(m.tags))
        // 색상 띠도 같이 (신발은 안 고름)
        val strip = ColorStripLook(0, 6, null)
        val withStrip = roundTrip(SeatMsg.Offer(3, 4, 5, peer, seat.code, 0, strip.pack())) as SeatMsg.Offer
        assertEquals(strip, ColorStripLook.unpack(withStrip.strip))
        assertEquals(seat, SeatLocation.fromCode(withStrip.seat))
        // 자리를 안 골랐으면 모름(-1)
        val bare = roundTrip(SeatMsg.Offer(3, 4, 5, peer)) as SeatMsg.Offer
        assertEquals(-1, bare.seat)
        assertEquals(-1, bare.strip)
    }

    @Test
    fun quiet_roundTrips() {
        assertEquals(SeatMsg.Quiet(3, true), roundTrip(SeatMsg.Quiet(3, true)))
        assertEquals(SeatMsg.Quiet(3, false), roundTrip(SeatMsg.Quiet(3, false)))
    }

    @Test
    fun invite_roundTrips() {
        assertEquals(SeatMsg.Invite(3, 9, -12345), roundTrip(SeatMsg.Invite(3, 9, -12345)))
    }

    @Test
    fun offer_roundTrips() {
        val m = roundTrip(SeatMsg.Offer(-5, 0x7abc0123, Line.size - 1, peer)) as SeatMsg.Offer
        assertEquals(-5, m.from)
        assertEquals(0x7abc0123, m.session)
        assertEquals(Line.size - 1, m.dest)
        assertEquals(look, m.giver.look)
        assertEquals(41, m.giver.kept)
        assertEquals(43, m.giver.total)
        assertEquals(-5, m.giver.device)  // 상대 폰 번호 = 보낸 폰
    }

    @Test
    fun acceptMatchSwappedPresence_roundTrip() {
        val a = roundTrip(SeatMsg.Accept(1, 2, peer)) as SeatMsg.Accept
        assertEquals(2, a.session); assertEquals(look, a.receiver.look)

        val secret = SeatCodec.bytes(Handoff.newSecret())
        val m = roundTrip(SeatMsg.Match(1, 2, 3, secret, true)) as SeatMsg.Match
        assertEquals(3, m.receiver); assertArrayEquals(secret, m.secret); assertTrue(m.confirmed)

        assertEquals(SeatMsg.Swapped(1, 2), roundTrip(SeatMsg.Swapped(1, 2)))
        assertEquals(SeatMsg.Swapped(1, 2, on = false), roundTrip(SeatMsg.Swapped(1, 2, on = false)))
        assertEquals(SeatMsg.Leave(1, 2), roundTrip(SeatMsg.Leave(1, 2)))
        val p = roundTrip(SeatMsg.Presence(9, peer)) as SeatMsg.Presence
        assertEquals(9, p.from); assertEquals(look, p.peer.look); assertNull(p.clock)
        // 열차 위치도 실어 보내 두 폰이 같은 역을 띄움 (출발 시각은 초 단위)
        val c = roundTrip(SeatMsg.Presence(9, peer, TrainClock(Line.size - 1, 1_796_000_123_456, Line.BACKWARD))) as SeatMsg.Presence
        assertEquals(Line.size - 1, c.clock!!.origin); assertEquals(Line.BACKWARD, c.clock!!.dir)
        assertEquals(1_796_000_123_000, c.clock!!.startedAt)
        assertEquals(Line.FORWARD, (roundTrip(SeatMsg.Presence(9, peer, TrainClock(0, 1_796_000_000_000, Line.FORWARD))) as SeatMsg.Presence).clock!!.dir)
    }

    @Test
    fun offer_carriesLine_oldFormatIsLine1() {
        // 호선은 색상 띠 3바이트의 남는 맨 위 4비트에 (24바이트 광고에 그대로 들어감)
        val m = roundTrip(SeatMsg.Offer(3, 4, 5, peer, strip = ColorStripLook(0, 6, null).pack(), line = 5)) as SeatMsg.Offer
        assertEquals(5, m.line)
        assertEquals(ColorStripLook(0, 6, null), ColorStripLook.unpack(m.strip))
        assertEquals(-1, (roundTrip(SeatMsg.Offer(3, 4, 5, peer, line = 9)) as SeatMsg.Offer).strip)  // 색 모름은 그대로
        // 예전 버전: 맨 위 4비트가 0(색 있음) 또는 15(색 모름) → 1호선
        val old = SeatCodec.encode(SeatMsg.Offer(3, 4, 5, peer, line = 1))
        old[old.size - 1] = (old[old.size - 1].toInt() or 0xF0).toByte()
        assertEquals(1, (SeatCodec.decode(old) as SeatMsg.Offer).line)
        old[old.size - 1] = (old[old.size - 1].toInt() and 0x0F).toByte()
        assertEquals(1, (SeatCodec.decode(old) as SeatMsg.Offer).line)
    }

    @Test
    fun presence_otherLineClockIgnored() {
        // 다른 호선 폰의 열차 위치는 역 번호가 달라 따르지 않음 (나머지는 그대로 받음)
        val bytes = SeatCodec.encode(SeatMsg.Presence(9, peer, TrainClock(3, 1_796_000_000_000, Line.FORWARD)))  // 1호선에서 보냄
        try {
            Line.select(2)
            val p = SeatCodec.decode(bytes) as SeatMsg.Presence
            assertEquals(9, p.from)
            assertNull(p.clock)
            assertEquals("시청", Line.at(0).name)  // 2호선 역 목록
        } finally {
            Line.select(1)
        }
        assertEquals(3, (SeatCodec.decode(bytes) as SeatMsg.Presence).clock!!.origin)
    }

    @Test
    fun talk_roundTripsAndPacksNewestFirst() {
        val long = "가".repeat(BleSeatNetwork.TALK_CHARS)  // 한글 60자 = 180바이트
        val bytes = SeatCodec.encode(SeatMsg.Talk(3, peer, listOf(7 to long, 6 to "고마워요", 5 to "여기 자리 비어 있나요?")))
        assertTrue("${bytes.size} bytes", bytes.size <= SeatCodec.EXT_MAX)
        val t = SeatCodec.decode(bytes) as SeatMsg.Talk
        assertEquals(look, t.sender.look)
        // 가장 긴 최근 말은 꼭 들어가고, 넘치는 옛말은 빠짐
        assertEquals(listOf(7 to long, 6 to "고마워요"), t.lines)

        val short = SeatCodec.decode(SeatCodec.encode(SeatMsg.Talk(3, peer, listOf(2 to "안녕 😀", 1 to "hi")))) as SeatMsg.Talk
        assertEquals(listOf(2 to "안녕 😀", 1 to "hi"), short.lines)
    }

    @Test
    fun game_roundTripsWithFullRoom() {
        val players = List(MiniGame.MAX_PLAYERS) { it * 1000 - 3 }
        val m = SeatMsg.Game(-3, peer, 0x7abc0123, MiniGame.BASEBALL.ordinal, -9, SeatMsg.Game.DONE, MiniGame.FAIL, players)
        val bytes = SeatCodec.encode(m)
        assertTrue("${bytes.size} bytes", bytes.size <= SeatCodec.EXT_MAX)
        val g = SeatCodec.decode(bytes) as SeatMsg.Game
        assertEquals(m.copy(player = g.player), g)
        assertEquals(look, g.player.look)
        assertTrue(g.isHost)
        // 모르는 게임 종류는 무시
        assertNull(SeatCodec.decode(bytes.copyOf().also { it[2 + 1 + 4 + 7 + 4] = 9 }))
    }

    @Test
    fun rudeWords_areCaughtEvenWithSpaces() {
        assertTrue(isRude("시 발 진짜"))
        assertTrue(isRude("이 병.신아"))
        assertTrue(!isRude("약냉방 칸이 4번째 칸이래요"))
        assertTrue(!isRude("고마워요"))
    }

    @Test
    fun bigTrustCounts_keepRatio() {
        val m = roundTrip(SeatMsg.Accept(1, 2, Peer(look, 500, 1000))) as SeatMsg.Accept
        assertEquals(255, m.receiver.total)
        assertEquals(127, m.receiver.kept)
    }

    @Test
    fun sessionAndSecret_matchOnBothPhones() {
        // 넘겨주는 사람의 세션 id·비밀값을 BLE로 받은 쪽이 똑같이 만들어야 같은 연결로 알아봄
        val h = Handoff.create(Role.GIVER, 25)
        val other = Handoff(Handoff.sessionId(SeatCodec.session(h)), Role.RECEIVER, SeatCodec.hex(SeatCodec.bytes(h.secret)), 25)
        assertEquals(h.id, other.id)
        assertEquals(h.secret, other.secret)
    }

    @Test
    fun garbage_isIgnored() {
        assertNull(SeatCodec.decode(byteArrayOf()))
        assertNull(SeatCodec.decode(byteArrayOf('X'.code.toByte(), 'Y'.code.toByte(), 0, 0, 0, 0, 1)))
        // 잘린 Offer (뒤의 좌석·태그·색상 띠 4바이트는 없어도 되는 값이라 그 앞 인상착의까지 자름)
        val offer = SeatCodec.encode(SeatMsg.Offer(1, 2, 4, peer))
        assertNull(SeatCodec.decode(offer.copyOf(offer.size - 7)))
        // 범위를 벗어난 역 번호
        assertNull(SeatCodec.decode(offer.copyOf().also { it[11] = 99 }))
        // 모르는 종류
        assertNull(SeatCodec.decode(SeatCodec.MAGIC + byteArrayOf(42, 0, 0, 0, 1)))
    }

    @Test
    fun distance_fromSignalStrength() {
        assertEquals(1.0, rssiMeters(-59), 0.01)
        assertTrue(rssiMeters(-80) > rssiMeters(-65))
        assertEquals("거리 재는 중", distanceText(null))
        assertEquals("바로 옆 · 약 1m", distanceText(0.4))
        assertEquals("약 2m 거리", distanceText(2.2))
        assertEquals("20m 이상 떨어짐", distanceText(35.0))
    }
}

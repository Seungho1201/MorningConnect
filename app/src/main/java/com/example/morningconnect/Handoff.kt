package com.example.morningconnect

import org.json.JSONObject
import java.security.SecureRandom

enum class Role { GIVER, RECEIVER }

// WAITING: 같은 칸에 알리고 기다리는 중 → MATCHED: 연결됨 (누군가 3초 눌러 끊을 때까지) → CANCELLED
enum class Stage { WAITING, MATCHED, CANCELLED }

// 상대방 정보 (블루투스로 받는 값). device = 상대 폰의 앱 안 번호 (BLE 메시지 주소)
class Peer(val look: Look, val kept: Int, val total: Int, val device: Int = 0) {
    val trust get() = Store.trustOf(kept, total)
}

// id = 세션 번호 4바이트(16진수 8자), secret = 8바이트(16진수 16자): BLE 광고 한 개에 들어가는 크기
class Handoff(
    val id: String,
    val role: Role,
    var secret: String,         // 연결 확정 메시지(BLE Match)에 실려 감
    var destStation: Int,        // 넘겨주는 사람이 내릴 역 (연결 중 '아직이에요'로 미루면 바뀜, SeatMsg.Dest)
    var stage: Stage = Stage.WAITING,
    var partner: Peer? = null,
) {
    // 자리 교체 완료: 나·상대가 각각 눌렀는지. 둘 다 누르면 연결이 끝남
    var swapped = false
    var partnerSwapped = false
    // 넘겨주는 사람의 내 자리: 좌석 (SeatLocation.code, 모르면 -1) + 소품 태그 (LookTag 비트).
    // 블루투스로 받아 저장만 함. TODO(동료 담당): 받는 사람 화면에 좌석 보여 주기 (MainActivity.showPartnerLook 주석 참고)
    var partnerSeat = -1
    var partnerTags = 0
    var partnerStrip = -1  // 상대 오늘의 룩 색상 띠 (ColorStripLook.pack, 모르면 -1)

    // 상대 아바타: 내 오늘의 룩과 같은 형식 (색만, 기본 모양). 예전 버전이 보낸 룩도 색만 뽑아 같은 모양으로
    val partnerAvatarLook get() = partnerColorLook?.toAvatarLook()

    // 상대 오늘의 룩 색: 받은 게 없으면(예전 버전) 상대 룩의 상의·하의·신발 색으로
    val partnerColorLook get() =
        if (partnerStrip >= 0) {
            // 색 띠에는 5부위 색만: 가방 종류·두 번째 가방은 상대 아바타 룩에서
            val avatar = partner?.look?.let(ColorStripLook::from)
            ColorStripLook.unpack(partnerStrip, avatar?.bagStyle ?: ColorStripLook.BACKPACK)
                .copy(bag2 = avatar?.bag2, bag2Style = avatar?.bag2Style ?: ColorStripLook.HAND)
        } else partner?.look?.let(ColorStripLook::from)

    val partnerSeatLocation get() = SeatLocation.fromCode(partnerSeat)

    // 상대 한 줄 룩: 상의·하의는 상대 룩에서, 태그는 자리 알림에서
    val partnerLookSummary get() = partner?.look?.let { LookSummary.from(it, LookTag.fromBits(partnerTags)) }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("role", role.name).put("secret", secret)
        .put("dest", destStation).put("stage", stage.name)
        .apply {
            partner?.let { put("pLook", it.look.toJson()).put("pKept", it.kept).put("pTotal", it.total).put("pDev", it.device) }
            put("swapped", swapped).put("pSwapped", partnerSwapped).put("pSeat", partnerSeat).put("pTags", partnerTags).put("pStrip", partnerStrip)
        }

    companion object {
        fun newSecret(): String {
            val b = ByteArray(8).also { SecureRandom().nextBytes(it) }
            return b.joinToString("") { "%02x".format(it) }
        }

        fun sessionId(session: Int) = "%08x".format(session)

        fun create(role: Role, dest: Int) = Handoff(sessionId(SecureRandom().nextInt()), role, newSecret(), dest)

        fun fromJson(o: JSONObject?): Handoff? {
            o ?: return null
            return runCatching {
                Handoff(
                    o.getString("id"), Role.valueOf(o.getString("role")), o.getString("secret"),
                    o.getInt("dest"), Stage.valueOf(o.getString("stage")),
                    o.optJSONObject("pLook")?.let { Peer(Look.fromJson(it), o.getInt("pKept"), o.getInt("pTotal"), o.optInt("pDev")) },
                ).apply { swapped = o.optBoolean("swapped"); partnerSwapped = o.optBoolean("pSwapped"); partnerSeat = o.optInt("pSeat", -1); partnerTags = o.optInt("pTags"); partnerStrip = o.optInt("pStrip", -1) }
            }.getOrNull()
        }
    }
}

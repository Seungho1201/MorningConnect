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
    val destStation: Int,        // 넘겨주는 사람이 내릴 역
    var stage: Stage = Stage.WAITING,
    var partner: Peer? = null,
) {
    // 자리 교체 완료: 나·상대가 각각 눌렀는지. 둘 다 누르면 연결이 끝남
    var swapped = false
    var partnerSwapped = false
    // 넘겨주는 사람이 앉은 대략 위치 (SeatSpot.code, 모르면 -1): 받는 사람 화면에 보여 줌
    var partnerSpot = -1

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("role", role.name).put("secret", secret)
        .put("dest", destStation).put("stage", stage.name)
        .apply {
            partner?.let { put("pLook", it.look.toJson()).put("pKept", it.kept).put("pTotal", it.total).put("pDev", it.device) }
            put("swapped", swapped).put("pSwapped", partnerSwapped).put("pSpot", partnerSpot)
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
                ).apply { swapped = o.optBoolean("swapped"); partnerSwapped = o.optBoolean("pSwapped"); partnerSpot = o.optInt("pSpot", -1) }
            }.getOrNull()
        }
    }
}

package com.example.morningconnect

import kotlin.random.Random

/**
 * 같은 칸 미니게임. 방장이 정한 seed 로 모두 같은 문제를 각자 풀고, 끝나면 점수만 광고해서 비교한다.
 * 블루투스 지연(몇 초)이 있어도 공평하게: 시간은 각 폰에서 잰다.
 */
enum class MiniGame(
    val title: String, val minutes: Int, val maxPlayers: Int, val lowerWins: Boolean,
    val badge: String?, val icon: Int, val rule: String,
) {
    REACTION("반응속도 대결", 1, 7, true, null, R.drawable.ic_bolt, "초록색이 되면\n바로 누르세요"),
    CHOSUNG("초성 퀴즈", 2, 7, false, "ㄱㄴ", 0, "초성을 보고\n1호선 역 이름 맞히기"),
    STATIONS("역 이름 이어 말하기", 2, 7, false, null, R.drawable.ic_chain, "지금 역의\n다음 역 이어 말하기"),
    BASEBALL("숫자 야구", 3, 2, true, "1:1", 0, "숨은 숫자 3개를\n먼저 맞히기");

    val meta get() = "${minutes}분 · " + if (maxPlayers == 2) "2명" else "2~${maxPlayers}명"
    val limitMs get() = minutes * 60_000L

    // 점수 표시. FAIL = 끝내지 못함
    fun scoreText(score: Int) = when {
        score == FAIL -> "못 맞혔어요"
        this == REACTION -> "평균 %.3f초".format(score / 1000f)
        this == BASEBALL -> "${score}번 만에"
        else -> "${score}개"
    }

    // 이만큼 모이면 바로 시작. carSize = 같은 칸 인원 (나 포함)
    fun startTarget(carSize: Int) = minOf(maxPlayers, START_AT, carSize).coerceAtLeast(2)

    fun waitingText(players: Int, carSize: Int) = (startTarget(carSize) - players).let { more ->
        if (more <= 0) "곧 시작해요" else "${if (more == 1) "한 " else more}명 더 오면 바로 시작해요"
    }

    // 점수 좋은 순서. 못 끝낸 사람은 맨 뒤
    val order: Comparator<Int> get() = compareBy<Int> { it == FAIL }.thenBy { if (lowerWins) it else -it }

    companion object {
        const val FAIL = -1
        const val START_AT = 4          // 이만큼 모이면 바로 시작 (디자인: "한 명 더 오면 바로 시작해요")
        const val REACTION_ROUNDS = 5
        const val MAX_PLAYERS = 7
    }
}

private const val CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"

// "강남" → "ㄱㄴ". 한글이 아닌 글자는 그대로
fun chosung(s: String) = s.map { if (it in '가'..'힣') CHO[(it - '가') / 588] else it }.joinToString("")

// 초성 퀴즈: 1호선 역 이름을 섞은 순서. 초성이 같은 다른 역(ㅅㄱ: 신길·석계)도 정답
fun chosungQuestions(seed: Int) = Line.stations.map { it.name }.shuffled(Random(seed))
fun chosungCorrect(question: String, answer: String) =
    answer.trim().let { a -> Line.indexOf(a) >= 0 && chosung(a) == chosung(question) }

// 역 이름 이어 말하기: 시작역과 방향
// 1호선은 끝이 있어서 먼 종점 쪽으로 출발 (오래 이어 말할 수 있게)
fun stationsStart(seed: Int) = Random(seed).nextInt(Line.size).let { it to if (it < Line.size / 2) Line.FORWARD else Line.BACKWARD }

// 반응속도: 판마다 초록불까지 기다리는 시간 (1.5~4초)
fun reactionDelays(seed: Int) = Random(seed).let { r -> List(MiniGame.REACTION_ROUNDS) { 1_500L + r.nextInt(2_500) } }

// 숫자 야구: 1~9 서로 다른 숫자 3개
fun baseballSecret(seed: Int) = ('1'..'9').shuffled(Random(seed)).take(3).joinToString("")

fun baseballValid(guess: String) = guess.length == 3 && guess.all { it in '1'..'9' } && guess.toSet().size == 3

// (스트라이크, 볼)
fun baseballJudge(secret: String, guess: String): Pair<Int, Int> {
    val strike = guess.indices.count { guess[it] == secret[it] }
    return strike to guess.count { it in secret } - strike
}

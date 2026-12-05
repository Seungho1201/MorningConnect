package com.example.morningconnect

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews

// 홈 화면 위젯: 앱을 먼저 켜지 않아도 '곧 내려요' · '주변 찾기'. 위에는 지금 상태 (같은 칸 인원 · 연결 중 · 연결 완료)
class SeatWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = update(context)

    companion object {
        const val ACTION_SEND_DOWN = "com.example.morningconnect.WIDGET_SEND_DOWN"
        const val ACTION_FIND = "com.example.morningconnect.WIDGET_FIND"

        // 상태가 바뀔 때마다 부름 (실시간 알림이 바뀔 때 · 찾기가 켜지고 꺼질 때 · 홈을 떠날 때 · 위젯 버튼을 누른 뒤)
        fun update(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, SeatWidget::class.java))
            if (ids.isNotEmpty()) manager.updateAppWidget(ids, views(context))
        }

        private fun views(context: Context): RemoteViews {
            val matched = Handoff.fromJson(context.store.handoff)?.stage == Stage.MATCHED
            val running = SeatService.running
            // 앱과 같은 규칙: '서 있어요'(자리 찾는 중)면 알릴 자리가 없어 '곧 내려요'를 흐리게 (누르면 홈만 열고 안 보냄)
            val standing = !matched && !SendDown.waiting && context.store.seat?.seated == false
            // 위젯은 런처가 그려서 화면 테마(?attr)를 못 씀: 지금 호선 테마에서 색을 꺼내 버튼 바탕에 입힘
            val theme = context.resources.newTheme().apply {
                applyStyle(R.style.Theme_MorningConnect, true)
                App.LINE_THEMES[Line.number]?.let { applyStyle(it, true) }
            }
            val a = theme.obtainStyledAttributes(intArrayOf(R.attr.lineColor, R.attr.lineSoft))
            val line = a.getColor(0, 0)
            val soft = a.getColor(1, 0)
            a.recycle()
            return RemoteViews(context.packageName, R.layout.widget_seat).apply {
                setTextViewText(R.id.lineNumber, Line.number.toString())
                setInt(R.id.lineBadge, "setColorFilter", line)
                setTextViewText(R.id.status, when {
                    running -> SeatService.now(context).title
                    matched -> "연결 완료"
                    else -> "주변 찾기 꺼짐"
                })
                setTextViewText(R.id.sendDownText, when {
                    matched -> "앱 열기"
                    SendDown.waiting -> "알림 취소"
                    else -> "곧 내려요"
                })
                setImageViewResource(R.id.sendDownIcon, if (matched) R.drawable.ic_link else R.drawable.ic_arrow_down)  // 홈 가운데 버튼과 같은 아이콘
                val ink = if (standing) context.getColor(R.color.hint) else context.getColor(R.color.white)
                setTextColor(R.id.sendDownText, ink)
                setInt(R.id.sendDownIcon, "setColorFilter", ink)
                setInt(R.id.sendDownBg, "setColorFilter", if (standing) context.getColor(R.color.chip) else line)
                setContentDescription(R.id.sendDown, if (standing) "곧 내려요, 서 있음이라 알릴 수 없어요" else null)
                // 연결되면 더 찾을 게 없어 로딩 표시를 멈추고 '찾기 완료'
                val searching = running && !matched
                setTextViewText(R.id.findText, when { matched -> "찾기 완료"; running -> "찾는 중"; else -> "주변 찾기" })
                setTextColor(R.id.findText, line)
                setImageViewResource(R.id.findIcon, if (matched) R.drawable.ic_check else R.drawable.ic_search)
                setInt(R.id.findIcon, "setColorFilter", line)
                setViewVisibility(R.id.findIcon, if (searching) View.GONE else View.VISIBLE)
                setViewVisibility(R.id.findSpin, if (searching) View.VISIBLE else View.GONE)
                // shortcut: Android 12 미만은 로딩 표시 색을 못 바꿔 1호선 색 그대로. 그 폰들을 챙겨야 하면 호선별 drawable
                if (Build.VERSION.SDK_INT >= 31) setColorStateList(R.id.findSpin, "setIndeterminateTintList", ColorStateList.valueOf(line))
                setInt(R.id.findBg, "setColorFilter", soft)
                setOnClickPendingIntent(R.id.sendDown, press(context, ACTION_SEND_DOWN))
                setOnClickPendingIntent(R.id.find, press(context, ACTION_FIND))
                setOnClickPendingIntent(R.id.root, press(context, Intent.ACTION_MAIN))  // 버튼 밖은 앱 열기
            }
        }

        private fun press(context: Context, action: String) = PendingIntent.getActivity(
            context, action.hashCode(),
            Intent(context, WidgetActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

// 위젯 버튼을 받는 보이지 않는 화면 (Theme.NoDisplay, 바로 닫힘). 화면을 거쳐야 블루투스 서비스를 앱 밖에서도 켤 수 있음.
// 할 수 있으면 앱을 띄우지 않고 바로 하고, 권한 · 블루투스 켜기 · 하차역 고르기처럼 물을 게 있으면 홈을 열어 거기서 이어 함
class WidgetActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = store
        // null = 여기서 끝냄 (앱을 안 띄움), "" = 홈만 엶, 그 밖 = 홈을 열며 넘길 요청
        val open: String? = when (intent.action) {
            SeatWidget.ACTION_FIND -> when {
                SeatService.running -> ""  // 이미 찾는 중: 앱을 열어 봄
                SeatService.start(this) -> null
                else -> MainActivity.EXTRA_FIND
            }
            SeatWidget.ACTION_SEND_DOWN -> when {
                SendDown.waiting -> { SendDown.cancel(this); null }
                Handoff.fromJson(store.handoff)?.stage == Stage.MATCHED -> ""  // 이미 연결 중: 앱에서
                store.seat?.seated == false -> ""  // 서 있음: 보내지 않고 홈만 (요청을 넘기면 앱이 켜지며 서 있음을 지운 뒤 보내 버림)
                store.stopsLeft() == null -> MainActivity.EXTRA_SEND_DOWN      // 하차역부터 (홈이 노선 카드를 펼침)
                SeatService.running || SeatService.start(this) -> { SendDown.start(this); null }
                else -> MainActivity.EXTRA_SEND_DOWN                            // 권한 · 블루투스 켜기부터
            }
            else -> ""
        }
        if (open != null) startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .apply { if (open.isNotEmpty()) putExtra(open, true) }
        )
        SeatWidget.update(this)
        finish()
    }
}

package com.example.morningconnect

import android.os.Bundle
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity

// 오늘의 룩을 따로 띄운 화면 (홈에서는 오른쪽 옆 화면으로 끼워 둠). 내용은 LookPage
class LookActivity : AppCompatActivity(), PageHost {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hostPage(savedInstanceState, R.id.pageLook) { LookPage() }
        growFromRing(R.color.home_bg)  // 홈 링 버튼에서 열었을 때 그 버튼으로 커지고 줄어듦 (다른 데서 열면 보통 전환)
        onBackPressedDispatcher.addCallback(this) {
            (supportFragmentManager.findFragmentById(R.id.pageLook) as? LookPage)?.leave { finishAfterTransition() } ?: finishAfterTransition()
        }
    }

    override fun closePage() = finishAfterTransition()
}

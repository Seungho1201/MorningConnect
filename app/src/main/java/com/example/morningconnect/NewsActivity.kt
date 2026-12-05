package com.example.morningconnect

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

// 뉴스를 따로 띄운 화면 (홈에서는 왼쪽 옆 화면으로 끼워 둠). 내용은 NewsPage
class NewsActivity : AppCompatActivity(), PageHost {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hostPage(savedInstanceState, R.id.pageNews) { NewsPage() }
        growFromRing(R.color.home_bg)  // 홈 링 버튼에서 열었을 때 그 버튼으로 커지고 줄어듦 (뒤로 가기는 finishAfterTransition)
    }

    override fun closePage() = finishAfterTransition()
}

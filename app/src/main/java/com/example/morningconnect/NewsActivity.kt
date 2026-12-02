package com.example.morningconnect

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

// 뉴스를 따로 띄운 화면 (홈에서는 왼쪽 옆 화면으로 끼워 둠). 내용은 NewsPage
class NewsActivity : AppCompatActivity(), PageHost {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hostPage(savedInstanceState, R.id.pageNews) { NewsPage() }
    }

    override fun closePage() = finish()
}

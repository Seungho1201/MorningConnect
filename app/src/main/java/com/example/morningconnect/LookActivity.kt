package com.example.morningconnect

import android.os.Bundle
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity

// 오늘의 룩을 따로 띄운 화면 (홈에서는 오른쪽 옆 화면으로 끼워 둠). 내용은 LookPage
class LookActivity : AppCompatActivity(), PageHost {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hostPage(savedInstanceState, R.id.pageLook) { LookPage() }
        onBackPressedDispatcher.addCallback(this) {
            (supportFragmentManager.findFragmentById(R.id.pageLook) as? LookPage)?.leave { finish() } ?: finish()
        }
    }

    override fun closePage() = finish()
}

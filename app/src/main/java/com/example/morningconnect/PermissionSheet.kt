package com.example.morningconnect

import android.os.Build
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import com.example.morningconnect.databinding.SheetPermissionsBinding
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

// 시스템 권한 창을 띄우기 전에 왜 받는지 설명. '확인'을 누를 때만 onOk (시스템 권한 요청),
// '나중에'·뒤로·밀어서 닫으면 onSkip
fun AppCompatActivity.explainPermissions(onSkip: () -> Unit = {}, onOk: () -> Unit) {
    val s = SheetPermissionsBinding.inflate(layoutInflater)
    val dialog = BottomSheetDialog(this).apply {
        setContentView(s.root)
        behavior.state = BottomSheetBehavior.STATE_EXPANDED
        behavior.skipCollapsed = true
    }
    s.notifyRow.isVisible = Build.VERSION.SDK_INT >= 33  // 그 아래 버전은 알림 권한을 따로 묻지 않음
    if (Build.VERSION.SDK_INT <= 30) {
        s.locationDesc.text = "지금 지나는 역과 열차 방향을 맞춰요. 이 휴대폰에서는 블루투스로 같은 칸 사람을 찾을 때도 필요해요."
    }
    var ok = false
    s.later.setOnClickListener { dialog.dismiss() }
    s.ok.setOnClickListener { ok = true; dialog.dismiss() }
    dialog.setOnDismissListener { if (ok) onOk() else onSkip() }
    dialog.show()
}

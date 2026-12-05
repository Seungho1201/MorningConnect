package com.example.morningconnect

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.io.File
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.children
import androidx.fragment.app.Fragment
import com.example.morningconnect.databinding.ActivityLookBinding
import com.example.morningconnect.databinding.SheetLookLeaveBinding
import com.example.morningconnect.databinding.SheetLookPhotoBinding
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject

// 오늘의 룩: 아바타는 그대로, 고르는 건 상의·하의·신발·가방·모자 색만. 같은 칸 사람에게 전달됨. (좌석은 홈의 '내 좌석')
// 색을 고르면 다음 부위로 저절로 넘어감 (상의 → 하의 → 신발 → 가방 → 모자). 가방·모자는 안 고르면 없음.
// 홈 오른쪽 화면 (홈을 왼쪽으로 밀면 옴, MainActivity). 다른 곳에서는 LookActivity 로 따로 띄움.
// 닫기(뒤로 가기·홈 쪽으로 밀기)는 띄운 곳이 leave() 로 물어보고 처리
class LookPage : Fragment(R.layout.activity_look) {
    private var _binding: ActivityLookBinding? = null
    private val binding get() = _binding!!
    private val ctx get() = requireContext()

    // 저장된 값과 고치는 중인 값 (다르면 떠날 때 저장할지 물어봄)
    private lateinit var savedLook: ColorStripLook
    private lateinit var look: ColorStripLook
    private var part = ColorStripLook.TOP  // 지금 고르는 부위
    private var bagSlot = 0                // 가방 탭에서 고치는 가방: 0 = 첫 번째, 1 = 두 번째

    // 사진으로 채우기: 앨범(사진 선택기, 권한 없음) 또는 카메라 앱(캐시 파일에 찍음, 권한 없음)
    private var analyzing = false
    private var cameraFile: File? = null
    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(::fillFromPhoto)
    }
    // QR 스캔 라이브러리가 CAMERA 권한을 선언해 둬서, 허용 전엔 카메라 앱으로 찍는 것도 막힘 → 먼저 권한
    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openCamera()
        else requireActivity().toast("카메라 권한이 있어야 찍을 수 있어요. 앨범에서 골라 주세요")
    }
    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = cameraFile ?: return@registerForActivityResult
        if (ok) fillFromPhoto(FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)) { file.delete() }
        else file.delete()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        _binding = ActivityLookBinding.bind(view)
        view.pageSetup()

        loadSaved()
        look = savedInstanceState?.getString("look")?.let { ColorStripLook.fromJson(JSONObject(it)) } ?: savedLook
        part = savedInstanceState?.getInt("part") ?: firstUnpicked()
        bagSlot = savedInstanceState?.getInt("bagSlot") ?: 0

        binding.header.set("오늘의 룩", "같은 칸 사람만\n볼 수 있어요") { requireActivity().onBackPressedDispatcher.onBackPressed() }
        // 오른쪽 부위 줄: 상의 / 하의 / 신발 + 고른 색 (누르면 그 부위로)
        ColorStripLook.PARTS.forEachIndexed { i, _ ->
            binding.parts.addView(TextView(ctx).apply {
                minHeight = 48.dp
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(12.dp, 4.dp, 8.dp, 4.dp)
                compoundDrawablePadding = 8.dp
                background = ctx.getDrawable(R.drawable.ripple_row)
                setOnClickListener { part = i; render() }
            })
        }

        ColorStripLook.PARTS.forEachIndexed { i, name ->
            binding.tabs.addView(TextView(ctx).apply {
                text = name
                textSize = 16f
                gravity = android.view.Gravity.CENTER
                setOnClickListener { part = i; render() }
            }, LinearLayout.LayoutParams(0, 48.dp, 1f).apply { if (i > 0) marginStart = 8.dp })
        }
        // 가방 두 개: 첫 번째 / 두 번째 (두 번째는 비어 있으면 '하나 더')
        repeat(2) { i ->
            binding.bagSlots.addView(TextView(ctx).apply {
                textSize = 14f
                gravity = android.view.Gravity.CENTER
                maxLines = 2
                setPadding(8.dp, 8.dp, 8.dp, 8.dp)
                setOnClickListener { bagSlot = i; render() }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = 8.dp })
        }
        // 가방 종류 칸: 백팩(등) / 숄더백(어깨) / 손가방(손)
        ColorStripLook.BAG_STYLES.forEachIndexed { i, name ->
            binding.bagStyles.addView(TextView(ctx).apply {
                text = android.text.SpannableStringBuilder().apply {
                    append(name, android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0)
                    append("\n")
                    append(ColorStripLook.BAG_STYLE_HINTS[i], android.text.style.RelativeSizeSpan(0.8f), 0)
                }
                textSize = 15f
                gravity = android.view.Gravity.CENTER
                setPadding(4.dp, 10.dp, 4.dp, 10.dp)
                setOnClickListener { look = if (bagSlot == 1) look.copy(bag2Style = i) else look.copy(bagStyle = i); render() }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = 8.dp })
        }
        CLOTH_COLORS.forEachIndexed { i, _ ->
            binding.swatches.addView(View(ctx).apply {
                tag = i
                isClickable = true
                isFocusable = true
                setOnClickListener { pick(i) }
            }, GridLayout.LayoutParams(GridLayout.spec(i / 6), GridLayout.spec(i % 6, 1f)).apply {
                width = 48.dp  // 동그라미가 찌그러지지 않게 정사각형, 터치 영역 48dp
                height = 48.dp
                setGravity(android.view.Gravity.CENTER)
                setMargins(2.dp, 4.dp, 2.dp, 4.dp)
            })
        }
        binding.fromPhoto.setOnClickListener { choosePhotoSource() }
        renderPhotoButton()
        binding.save.setOnClickListener {
            save()
            (activity as? PageHost)?.closePage()
        }
        render()
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    // 다시 보일 때: 고치던 게 없으면 다른 데서 바꾼 값(첫 화면의 좌석 고르기 등)으로 맞춤
    override fun onResume() {
        super.onResume()
        if (!::look.isInitialized || changed()) return
        loadSaved(); look = savedLook; render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::look.isInitialized) return
        outState.putString("look", look.toJson().toString())
        outState.putInt("part", part)
        outState.putInt("bagSlot", bagSlot)
    }

    private fun loadSaved() {
        val store = ctx.store
        savedLook = store.colorLook  // 처음이면 예전 오늘의 룩(아바타)의 색에서 옮겨 옴
    }

    private fun changed() = look.copy(updatedAt = 0) != savedLook.copy(updatedAt = 0)

    private fun firstUnpicked() = ColorStripLook.PARTS.indices.firstOrNull { look.color(it) == null } ?: ColorStripLook.TOP

    // 색 고르기: 바로 띠에 반영, 다음 부위로 (신발에서 멈춤). 같은 색을 다시 누르면 해제
    private fun pick(color: Int) {
        // 두 번째 가방: 고르고 나서도 가방 탭에 머묾
        if (part == ColorStripLook.BAG && bagSlot == 1) {
            look = look.copy(bag2 = if (look.bag2 == color) null else color)
            render(); return
        }
        if (look.color(part) == color) {
            look = look.with(part, null)
        } else {
            look = look.with(part, color)
            if (part < ColorStripLook.PARTS.lastIndex) part++  // 상의 → 하의 → 신발 → 가방 → 모자
        }
        render()
    }

    private fun render() {
        if (_binding == null) return
        binding.character.look = look.toAvatarLook()
        binding.parts.children.forEachIndexed { i, v ->
            val c = look.color(i)
            (v as TextView).text = android.text.SpannableStringBuilder().apply {
                append(ColorStripLook.PARTS[i], android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0)
                append("\n")
                append(c?.let { ColorStripLook.SHORT_NAMES[it] + if (i == ColorStripLook.BAG) " ${look.bagStyleName}" else "" }
                    ?: if (i >= ColorStripLook.BAG) "없음" else "선택 안 함")
                if (i == ColorStripLook.BAG) look.bag2Label()?.let { append("\n+ $it") }
            }
            v.textSize = 14f
            v.setTextColor(ctx.getColor(if (i == part) R.color.seat_accent else R.color.seat_sub))
            v.setCompoundDrawablesRelativeWithIntrinsicBounds(partDot(c), null, null, null)
            v.isSelected = i == part
            v.contentDescription = "${ColorStripLook.PARTS[i]} ${look.partLabel(i) ?: "선택 안 함"}" +
                (if (i == ColorStripLook.BAG) look.bag2Label()?.let { ", 하나 더 $it" } ?: "" else "") +
                ". 눌러서 ${ColorStripLook.PARTS[i]} 색 고르기"
        }
        binding.summary.text = look.summary().ifEmpty { "색을 고르면 여기에 보여요" }
        binding.summary.setTextColor(ctx.getColor(if (look.isEmpty) R.color.seat_sub else R.color.text_main))

        binding.tabs.children.forEachIndexed { i, v ->
            val c = look.color(i)
            (v as TextView).linePill(i == part)
            v.contentDescription = "${ColorStripLook.PARTS[i]} 탭, ${c?.let { ColorStripLook.SHORT_NAMES[it] } ?: "선택 안 함"}"
        }
        val onBag = part == ColorStripLook.BAG
        val second = onBag && bagSlot == 1
        binding.colorLabel.text = if (onBag) "가방 종류" else "${ColorStripLook.PARTS[part]} 색"
        binding.bagSlots.visibility = if (onBag) View.VISIBLE else View.GONE
        binding.bagStyles.visibility = if (onBag) View.VISIBLE else View.GONE
        binding.bagColorLabel.visibility = if (onBag) View.VISIBLE else View.GONE
        binding.bagColorLabel.text = if (second) "두 번째 가방 색 (다시 누르면 빼기)" else "가방 색"
        binding.bagSlots.children.forEachIndexed { i, v ->
            val on = i == bagSlot
            val label = if (i == 0) look.partLabel(ColorStripLook.BAG) else look.bag2Label()
            (v as TextView).text = android.text.SpannableStringBuilder().apply {
                append(if (i == 0) "첫 번째 가방" else "두 번째 가방", android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0)
                append("\n")
                append(label ?: if (i == 0) "없음" else "+ 하나 더", android.text.style.RelativeSizeSpan(0.85f), 0)
            }
            v.isSelected = on
            v.background = roundBox(
                ctx.getColor(if (on) R.color.line_color else R.color.white), 14,
                ctx.getColor(if (on) R.color.line_color else R.color.home_line), 1,
            )
            v.setTextColor(ctx.getColor(if (on) R.color.white else R.color.text_main))
            v.contentDescription = (if (i == 0) "첫 번째 가방, " else "두 번째 가방, ") + (label ?: "없음") + if (on) ", 선택됨" else ""
        }
        binding.bagStyles.children.forEachIndexed { i, v ->
            val on = i == if (second) look.bag2Style else look.bagStyle
            (v as TextView).isSelected = on
            v.background = roundBox(
                ctx.getColor(if (on) R.color.line_soft else R.color.white), 16,
                ctx.getColor(if (on) R.color.line_color else R.color.home_line), if (on) 2 else 1,
            )
            v.setTextColor(ctx.getColor(if (on) R.color.line_color else R.color.text_main))
            v.contentDescription = "${ColorStripLook.BAG_STYLES[i]}, ${ColorStripLook.BAG_STYLE_HINTS[i]}" + if (on) ", 선택됨" else ""
        }
        val picked = if (second) look.bag2 else look.color(part)
        binding.swatches.children.forEach { sw ->
            val i = sw.tag as Int
            val on = i == picked
            sw.isSelected = on
            sw.contentDescription = ColorStripLook.SHORT_NAMES[i] + if (on) ", 선택됨. 다시 누르면 해제" else ""
            val dot = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(CLOTH_COLORS[i].argb)
                setStroke(1.dp, ctx.getColor(R.color.strip_border))
            }
            val ring = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(3.dp, if (on) ctx.getColor(R.color.seat_accent) else Color.TRANSPARENT)
            }
            sw.background = LayerDrawable(arrayOf(ring, InsetDrawable(dot, if (on) 6.dp else 3.dp)))
        }

        binding.save.isEnabled = !look.isEmpty  // 색 하나 이상
    }

    // 아래에서 올라오는 AI 시트: 사진 찍기 / 앨범에서 고르기 두 칸 + 잘 찍는 법
    private fun choosePhotoSource() {
        if (analyzing) return
        val s = SheetLookPhotoBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(ctx).apply {
            setContentView(s.root)
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
        }
        // 시트 둥근 모서리 밖이 흰색으로 보이지 않게 (바탕은 레이아웃의 AI 카드)
        (s.root.parent as? View)?.setBackgroundColor(Color.TRANSPARENT)
        s.camera.setOnClickListener { dialog.dismiss(); openCamera() }
        s.album.setOnClickListener {
            dialog.dismiss()
            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        dialog.show()
    }

    private fun openCamera() {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            cameraPermission.launch(Manifest.permission.CAMERA)
            return
        }
        val dir = File(ctx.cacheDir, "look").apply { mkdirs() }
        val file = File(dir, "look.jpg").also { cameraFile = it }
        try {
            takePhoto.launch(FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file))
        } catch (e: ActivityNotFoundException) {
            requireActivity().toast("카메라 앱을 찾을 수 없어요. 앨범에서 골라 주세요")
        } catch (e: SecurityException) {
            requireActivity().toast("카메라를 열 수 없어요. 앨범에서 골라 주세요")
        }
    }

    // 서버(Claude)가 알아낸 색으로 5부위를 채움. 저장은 하지 않음: 사용자가 보고 고친 뒤 '오늘의 룩 저장'
    private fun fillFromPhoto(uri: Uri, done: () -> Unit = {}) {
        analyzing = true
        renderPhotoButton()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val found = LookFromPhoto.analyze(ctx.applicationContext, uri)
                if (found.isEmpty) {
                    requireActivity().toast("옷 색을 찾지 못했어요. 옷이 잘 보이게 다시 찍어 주세요")
                } else {
                    look = found.copy(updatedAt = look.updatedAt)
                    part = firstUnpicked()
                    render()
                    requireActivity().toast("사진에서 색을 채웠어요. 확인하고 저장해 주세요")
                }
            } catch (e: LookFromPhoto.Failure) {
                requireActivity().toast(e.message ?: "색을 알아보지 못했어요")
            } catch (e: org.json.JSONException) {
                requireActivity().toast("색을 알아보지 못했어요. 잠시 후 다시 해 주세요")
            } finally {
                done()
                analyzing = false
                renderPhotoButton()
            }
        }
    }

    // AI 카드: 분석 중엔 반짝임 대신 도는 표시 + 설명 바꿈, 누를 수 없음
    private fun renderPhotoButton() {
        if (_binding == null) return
        with(binding) {
            fromPhoto.isEnabled = !analyzing
            fromPhoto.isClickable = !analyzing
            fromPhotoIcon.visibility = if (analyzing) View.INVISIBLE else View.VISIBLE
            fromPhotoProgress.visibility = if (analyzing) View.VISIBLE else View.GONE
            fromPhotoChevron.visibility = if (analyzing) View.INVISIBLE else View.VISIBLE
            fromPhotoDesc.text = if (analyzing) "AI가 옷 색을 알아보는 중이에요…" else "사진 한 장이면 옷 색을 알아서 골라 줘요"
            fromPhoto.contentDescription = if (analyzing) "AI가 사진에서 옷 색을 알아보는 중"
                else "AI 사진으로 채우기. 사진을 찍거나 골라서 옷 색을 채워요"
        }
    }

    // 부위 줄의 색 동그라미 (안 고르면 점선 빈 원)
    private fun partDot(c: Int?) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setSize(20.dp, 20.dp)
        if (c != null) { setColor(CLOTH_COLORS[c].argb); setStroke(1.dp, ctx.getColor(R.color.strip_border)) }
        else { setColor(Color.TRANSPARENT); setStroke(2.dp, ctx.getColor(R.color.strip_border), 4.dp.toFloat(), 3.dp.toFloat()) }
    }

    // 저장: 색상 띠 + 아바타 모델의 색(채팅 이름 등) + 내 자리 (좌석을 비웠으면 지움)
    private fun save() {
        val store = ctx.store
        val stamped = look.copy(updatedAt = System.currentTimeMillis())
        store.colorLook = stamped
        store.look = stamped.toAvatarLook()  // 아바타도 고른 색만으로 (종류·가방·모자 없음): 같은 칸 사람에게 이렇게 보임
        look = stamped; savedLook = stamped
    }

    // 이 화면을 떠날 때: 바꾼 게 있으면 저장할지 물어보고 then (계속 고르기면 stay). 색이 하나도 없으면 저장은 없음
    fun leave(stay: () -> Unit = {}, then: () -> Unit) {
        if (!::look.isInitialized || !changed()) { then(); return }
        val canSave = !look.isEmpty
        // 아래에서 올라오는 시트: 바꾼 룩 미리보기 + 저장하기 / 저장 안 하고 나가기 / 계속 고르기
        val s = SheetLookLeaveBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(ctx).apply {
            setContentView(s.root)
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
        }
        s.preview.look = look.toAvatarLook()
        s.title.text = if (canSave) "바꾼 오늘의 룩을\n저장할까요?" else "옷 색을 하나도\n고르지 않았어요"
        s.summary.text = look.summary()
        s.summary.visibility = if (canSave) View.VISIBLE else View.GONE
        s.desc.text = if (canSave) "저장하면 같은 칸 사람에게 이렇게 보여요" else "나가면 바꾼 내용은 저장되지 않아요"
        s.save.visibility = if (canSave) View.VISIBLE else View.GONE
        s.discard.text = if (canSave) "저장 안 하고 나가기" else "그냥 나가기"

        // 무엇을 눌렀는지에 따라 닫힌 뒤 한 번만 처리 (밀어 내리거나 뒤로 가기는 '계속 고르기')
        var after: () -> Unit = stay
        s.save.setOnClickListener { after = { save(); then() }; dialog.dismiss() }
        s.discard.setOnClickListener { after = { look = savedLook; render(); then() }; dialog.dismiss() }
        s.stay.setOnClickListener { dialog.dismiss() }
        dialog.setOnDismissListener { after() }
        dialog.show()
    }
}

// 내 좌석 저장 (첫 화면 · 홈의 내 좌석). null 이면 지움
fun saveSeat(context: android.content.Context, seat: SeatLocation?) {
    val store = context.store
    store.todaySeat = seat?.let { TodaySeat(it, store.lookSummary) }
    store.seat = seat?.let { SeatSpot(seated = true, side = it.side.ordinal, block = it.section) }
}

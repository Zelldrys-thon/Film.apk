package com.cinemahub.app.ui.premium

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.cinemahub.app.R
import com.cinemahub.app.core.premium.PremiumManager
import com.cinemahub.app.databinding.DialogPremiumUpgradeBinding
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

class PremiumBottomSheetFragment : BottomSheetDialogFragment() {

    private var _binding: DialogPremiumUpgradeBinding? = null
    private val binding get() = _binding!!

    private var paymentConfig: PremiumManager.PaymentConfig? = null
    private var selectedPlan: PremiumManager.VipPlan? = null
    private var selectedMethod: PremiumManager.PaymentMethod = PremiumManager.PaymentMethod.BCA_TRANSFER
    private var activeOrder: PremiumManager.PaymentOrder? = null
    private var countdownTimer: CountDownTimer? = null
    private var pollingJob: Job? = null

    private var attachedProofBase64: String? = null
    private var attachedProofMime: String? = null

    var onActivatedCallback: (() -> Unit)? = null

    private val proofPickerLauncher =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
            if (uri != null) encodeProofImage(uri)
        }

    private val legacyProofPickerLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) encodeProofImage(uri)
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogPremiumUpgradeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupMethodSelection()
        loadDynamicPackagesFromBackend()

        binding.btnPremiumClose.setOnClickListener { dismiss() }
        binding.btnRetryPlans.setOnClickListener { loadDynamicPackagesFromBackend() }

        binding.tvToggleVoucher.setOnClickListener {
            val isVisible = binding.cardVoucherSection.visibility == View.VISIBLE
            binding.cardVoucherSection.visibility = if (isVisible) View.GONE else View.VISIBLE
            binding.tvToggleVoucher.text = if (isVisible) {
                "Punya kode voucher aktivasi? Ketuk di sini ▾"
            } else {
                "Sembunyikan kode voucher ▴"
            }
        }

        binding.btnProceedCheckout.setOnClickListener { startCheckout() }

        binding.btnCopyBca.setOnClickListener {
            val accNo = activeOrder?.accountNumber?.ifBlank { paymentConfig?.accountNumber }
                ?: PremiumManager.BCA_ACCOUNT_NO
            copyToClipboard("Nomor Rekening BCA", accNo)
            Toast.makeText(requireContext(), "Nomor rekening BCA $accNo disalin", Toast.LENGTH_SHORT).show()
        }

        binding.btnOpenMbca.setOnClickListener {
            val accNo = activeOrder?.accountNumber?.ifBlank { paymentConfig?.accountNumber }
                ?: PremiumManager.BCA_ACCOUNT_NO
            copyToClipboard("Nomor Rekening BCA", accNo)
            val bcaIntent = requireContext().packageManager.getLaunchIntentForPackage("com.bca")
            if (bcaIntent != null) {
                startActivity(bcaIntent)
            } else {
                Toast.makeText(
                    requireContext(),
                    "Nomor rekening BCA disalin. Silakan buka aplikasi m-BCA Anda.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        binding.ivQrisOfficial.setOnClickListener { showQrisZoomDialog() }
        binding.btnZoomQris.setOnClickListener { showQrisZoomDialog() }
        binding.btnSaveQris.setOnClickListener { saveQrisToGallery() }

        binding.btnAttachProof.setOnClickListener { openProofPicker() }
        binding.btnSubmitProof.setOnClickListener { submitManualProof() }

        binding.btnCheckOrderStatus.setOnClickListener {
            val order = activeOrder ?: return@setOnClickListener
            checkStatusOnce(order.orderId, manualTrigger = true)
        }

        binding.tvBackToMethods.setOnClickListener {
            stopTimersAndPolling()
            binding.layoutPaymentWaiting.visibility = View.GONE
            binding.layoutCheckoutStep.visibility = View.VISIBLE
        }

        binding.btnRedeemVoucher.setOnClickListener {
            val code = binding.etVoucherCode.text.toString().trim()
            if (code.isBlank()) {
                Toast.makeText(requireContext(), "Masukkan kode voucher lisensi terlebih dahulu", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            binding.btnRedeemVoucher.isEnabled = false
            binding.pbRedeemLoading.visibility = View.VISIBLE

            PremiumManager.redeemVoucher(code) { success, message ->
                if (!isAdded || _binding == null) return@redeemVoucher
                binding.btnRedeemVoucher.isEnabled = true
                binding.pbRedeemLoading.visibility = View.GONE

                if (success) {
                    showActivationSuccessDialog()
                } else {
                    AlertDialog.Builder(requireContext())
                        .setTitle("Aktivasi Gagal")
                        .setMessage(message)
                        .setPositiveButton("Coba Lagi", null)
                        .show()
                }
            }
        }
    }

    private fun loadDynamicPackagesFromBackend() {
        binding.pbPlansLoading.visibility = View.VISIBLE
        binding.layoutPlansError.visibility = View.GONE
        binding.btnProceedCheckout.isEnabled = false

        PremiumManager.fetchPaymentConfig { config, error ->
            if (!isAdded || _binding == null) return@fetchPaymentConfig
            binding.pbPlansLoading.visibility = View.GONE

            if (config == null || config.plans.isEmpty()) {
                binding.layoutPlansError.visibility = View.VISIBLE
                binding.tvPlansError.text = error ?: "Belum ada paket VIP yang aktif di backend."
                return@fetchPaymentConfig
            }

            paymentConfig = config
            val defaultPlan = config.plans.getOrNull(1) ?: config.plans.first()
            selectedPlan = defaultPlan
            renderDynamicPlanCards(config.plans)
            selectPlan(defaultPlan)
        }
    }

    private fun renderDynamicPlanCards(plans: List<PremiumManager.VipPlan>) {
        val container = binding.containerDynamicPlans
        container.removeAllViews()
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).roundToInt()

        plans.forEach { plan ->
            val isSelected = plan.id == selectedPlan?.id
            val card = MaterialCardView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(128), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
                radius = dp(14).toFloat()
                cardElevation = 0f
                setCardBackgroundColor(
                    ContextCompat.getColor(ctx, if (isSelected) R.color.bg_surface_elevated else R.color.bg_surface)
                )
                strokeWidth = dp(if (isSelected) 2 else 1)
                strokeColor = ContextCompat.getColor(ctx, if (isSelected) R.color.vip_gold else R.color.stroke_card)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectPlan(plan)
                    renderDynamicPlanCards(plans)
                }
            }

            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(10), dp(12), dp(10), dp(12))
            }

            val badgeText = TextView(ctx).apply {
                text = plan.badge.ifBlank { plan.status }
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTextColor(ContextCompat.getColor(ctx, if (isSelected) R.color.vip_gold else R.color.text_muted))
            }

            val nameText = TextView(ctx).apply {
                text = plan.title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                setPadding(0, dp(4), 0, 0)
            }

            val priceText = TextView(ctx).apply {
                text = plan.priceFormatted
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(ContextCompat.getColor(ctx, if (isSelected) R.color.vip_gold else Color.WHITE.let { R.color.text_primary }))
                setPadding(0, dp(4), 0, 0)
            }

            val durText = TextView(ctx).apply {
                text = "${plan.durationLabel} • ${plan.status}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
                setPadding(0, dp(2), 0, 0)
            }

            col.addView(badgeText)
            col.addView(nameText)
            col.addView(priceText)
            col.addView(durText)
            card.addView(col)
            container.addView(card)
        }
    }

    private fun selectPlan(plan: PremiumManager.VipPlan) {
        selectedPlan = plan
        binding.tvSelectedPlanSummary.text = "${plan.title} (${plan.durationLabel})"
        binding.tvSelectedPlanPrice.text = plan.priceFormatted
        binding.btnProceedCheckout.text = "Lanjut Bayar • ${plan.priceFormatted}"
        binding.btnProceedCheckout.isEnabled = true

        val benefitsContainer = binding.containerDynamicBenefits
        benefitsContainer.removeAllViews()
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).roundToInt()

        plan.benefits.forEachIndexed { idx, benefit ->
            val tv = TextView(ctx).apply {
                text = "✓  $benefit"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                if (idx > 0) setPadding(0, dp(6), 0, 0)
            }
            benefitsContainer.addView(tv)
        }
    }

    private fun setupMethodSelection() {
        binding.cardMethodBca.setOnClickListener { selectMethod(PremiumManager.PaymentMethod.BCA_TRANSFER) }
        binding.cardMethodQris.setOnClickListener { selectMethod(PremiumManager.PaymentMethod.QRIS) }
        selectMethod(selectedMethod)
    }

    private fun selectMethod(method: PremiumManager.PaymentMethod) {
        selectedMethod = method
        applyMethodCardStyle(binding.cardMethodBca, method == PremiumManager.PaymentMethod.BCA_TRANSFER)
        applyMethodCardStyle(binding.cardMethodQris, method == PremiumManager.PaymentMethod.QRIS)
    }

    private fun startCheckout() {
        val plan = selectedPlan ?: return
        binding.btnProceedCheckout.isEnabled = false
        binding.pbCheckoutLoading.visibility = View.VISIBLE

        PremiumManager.createPaymentOrder(plan.id, selectedMethod) { order, error ->
            if (!isAdded || _binding == null) return@createPaymentOrder
            binding.btnProceedCheckout.isEnabled = true
            binding.pbCheckoutLoading.visibility = View.GONE

            if (order == null) {
                AlertDialog.Builder(requireContext())
                    .setTitle("Gagal Memulai Pembayaran")
                    .setMessage(error ?: "Tidak dapat terhubung ke server pembayaran.")
                    .setPositiveButton("Mengerti", null)
                    .show()
                return@createPaymentOrder
            }

            showWaitingPaymentStep(order)
        }
    }

    private fun showWaitingPaymentStep(order: PremiumManager.PaymentOrder) {
        activeOrder = order
        attachedProofBase64 = null
        attachedProofMime = null
        binding.tvAttachedProofName.text = "Belum ada foto dipilih"
        binding.etClaimedAmount.setText(order.amount.toString())

        binding.layoutCheckoutStep.visibility = View.GONE
        binding.cardVoucherSection.visibility = View.GONE
        binding.layoutPaymentWaiting.visibility = View.VISIBLE

        binding.tvPaymentMethodTitle.text = if (order.method == "BCA_TRANSFER") "BCA Transfer" else "QRIS"
        binding.tvOrderId.visibility = View.GONE
        binding.tvPaymentAmount.text = formatRupiah(order.amount)
        updateStatusBadge(order.status)

        if (order.method == "BCA_TRANSFER") {
            binding.layoutBcaContainer.visibility = View.VISIBLE
            binding.layoutQrisContainer.visibility = View.GONE
            binding.tvBcaAccountHolder.text = "Bank BCA • a.n. ${order.accountName}"
            binding.tvBcaAccountNumber.text = order.accountNumber
        } else {
            binding.layoutBcaContainer.visibility = View.GONE
            binding.layoutQrisContainer.visibility = View.VISIBLE
            binding.ivQrisOfficial.setImageResource(R.drawable.qris_official)
            binding.tvQrisHint.text = if (order.qrisMode == "DYNAMIC_GATEWAY") {
                "Scan QRIS di atas dengan aplikasi pembayaran Anda. Status akan aktif otomatis setelah terkonfirmasi."
            } else {
                "1. Transfer sesuai nominal melalui scan QRIS\n2. Masukkan nama pengirim di bawah\n3. Konfirmasi ke admin, tunggu hingga dikonfirmasi"
            }
        }

        val showProofForm = order.qrisMode != "DYNAMIC_GATEWAY" || order.method == "BCA_TRANSFER"
        binding.layoutProofSubmission.visibility = if (showProofForm) View.VISIBLE else View.GONE
        binding.tvWaitingVerificationInfo.visibility = View.GONE

        startCountdown(order.expiresAt, order.serverTime)
        startAutoPolling(order.orderId)
    }

    private fun updateStatusBadge(status: String) {
        binding.tvTransactionStatusBadge.text = status
        val colorRes = when (status) {
            "PAID" -> R.color.status_success
            "WAITING_VERIFICATION" -> R.color.cinema_accent
            "REJECTED", "EXPIRED", "REFUNDED" -> R.color.status_error
            else -> R.color.vip_gold
        }
        binding.tvTransactionStatusBadge.setTextColor(ContextCompat.getColor(requireContext(), colorRes))
    }

    private fun openProofPicker() {
        try {
            proofPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (_: Exception) {
            legacyProofPickerLauncher.launch("image/*")
        }
    }

    private fun encodeProofImage(uri: Uri) {
        lifecycleScope.launch {
            val encoded = withContext(Dispatchers.IO) {
                runCatching {
                    requireContext().contentResolver.openInputStream(uri)?.use { stream ->
                        val bmp = BitmapFactory.decodeStream(stream) ?: return@use null
                        val maxDim = 1024
                        val scale = minOf(1f, maxDim.toFloat() / maxOf(bmp.width, bmp.height).coerceAtLeast(1))
                        val scaled = if (scale < 1f) {
                            Bitmap.createScaledBitmap(
                                bmp,
                                (bmp.width * scale).roundToInt().coerceAtLeast(1),
                                (bmp.height * scale).roundToInt().coerceAtLeast(1),
                                true
                            )
                        } else {
                            bmp
                        }
                        val out = ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.JPEG, 75, out)
                        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                    }
                }.getOrNull()
            }
            if (!isAdded || _binding == null) return@launch
            if (encoded != null) {
                attachedProofBase64 = encoded
                attachedProofMime = "image/jpeg"
                binding.tvAttachedProofName.text = "Bukti foto siap dikirim"
            } else {
                Toast.makeText(requireContext(), "Gagal membaca foto bukti.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun submitManualProof() {
        val order = activeOrder ?: return
        val claimed = binding.etClaimedAmount.text.toString().trim().toIntOrNull() ?: 0
        val sender = binding.etSenderName.text.toString().trim()
        val refNote = binding.etReferenceNote.text.toString().trim()

        if (claimed != order.amount) {
            Toast.makeText(requireContext(), "Nominal harus sesuai tagihan ${formatRupiah(order.amount)}", Toast.LENGTH_SHORT).show()
            return
        }
        if (sender.length < 2) {
            Toast.makeText(requireContext(), "Masukkan nama pengirim terlebih dahulu", Toast.LENGTH_SHORT).show()
            return
        }

        binding.btnSubmitProof.isEnabled = false
        PremiumManager.submitPaymentProof(
            orderId = order.orderId,
            claimedAmount = claimed,
            senderName = sender,
            referenceNote = refNote,
            fileBase64 = attachedProofBase64,
            mimeType = attachedProofMime
        ) { success, newStatus, message ->
            if (!isAdded || _binding == null) return@submitPaymentProof
            binding.btnSubmitProof.isEnabled = true
            Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
            if (success) {
                updateStatusBadge(newStatus)
                binding.layoutProofSubmission.visibility = View.GONE
                binding.tvWaitingVerificationInfo.visibility = View.VISIBLE
            }
        }
    }

    private fun showQrisZoomDialog() {
        val ctx = requireContext()
        val dialog = Dialog(ctx, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xF005070B.toInt())
            setPadding(32, 32, 32, 32)
            setOnClickListener { dialog.dismiss() }
        }
        val img = ImageView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            setImageResource(R.drawable.qris_official)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.WHITE)
            setPadding(24, 24, 24, 24)
        }
        val hint = TextView(ctx).apply {
            text = "Ketuk di mana saja untuk menutup"
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 20, 0, 12)
        }
        container.addView(img)
        container.addView(hint)
        dialog.setContentView(container)
        dialog.show()
    }

    private fun saveQrisToGallery() {
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val bmp = BitmapFactory.decodeResource(resources, R.drawable.qris_official) ?: return@runCatching false
                    val fileName = "CinemaHub_QRIS_${System.currentTimeMillis()}.jpg"
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/CinemaHub")
                        }
                        val resolver = requireContext().contentResolver
                        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
                        resolver.openOutputStream(uri)?.use { out ->
                            bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
                        }
                    } else {
                        val dir = File(requireContext().getExternalFilesDir(Environment.DIRECTORY_PICTURES), "CinemaHub")
                        if (!dir.exists()) dir.mkdirs()
                        val file = File(dir, fileName)
                        FileOutputStream(file).use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 95, out) }
                        MediaScannerConnection.scanFile(requireContext(), arrayOf(file.absolutePath), arrayOf("image/jpeg"), null)
                    }
                    true
                }.getOrDefault(false)
            }
            if (!isAdded) return@launch
            Toast.makeText(
                requireContext(),
                if (saved) "Gambar QRIS tersimpan ke Galeri Pictures/CinemaHub" else "Gagal menyimpan gambar QRIS",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun startCountdown(expiresAt: Long, serverTime: Long) {
        countdownTimer?.cancel()
        val baseNow = if (serverTime > 0L) serverTime else System.currentTimeMillis()
        val remaining = (expiresAt - baseNow).coerceAtLeast(1_000L)
        countdownTimer = object : CountDownTimer(remaining, 1_000L) {
            override fun onTick(millisUntilFinished: Long) {
                if (_binding == null) return
                val totalSec = millisUntilFinished / 1000L
                binding.tvPaymentCountdown.text = String.format(Locale.US, "%02d:%02d", totalSec / 60L, totalSec % 60L)
            }

            override fun onFinish() {
                if (_binding != null) binding.tvPaymentCountdown.text = "00:00"
            }
        }.start()
    }

    private fun startAutoPolling(orderId: String) {
        pollingJob?.cancel()
        pollingJob = viewLifecycleOwner.lifecycleScope.launch {
            while (isActive) {
                delay(5_000L)
                checkStatusOnce(orderId, manualTrigger = false)
            }
        }
    }

    private fun checkStatusOnce(orderId: String, manualTrigger: Boolean) {
        if (manualTrigger) binding.btnCheckOrderStatus.isEnabled = false
        PremiumManager.checkPaymentOrderStatus(orderId) { status, isVip, reason, error ->
            if (!isAdded || _binding == null) return@checkPaymentOrderStatus
            if (manualTrigger) binding.btnCheckOrderStatus.isEnabled = true

            if (status != "ERROR") {
                updateStatusBadge(status)
            }

            when {
                status == "PAID" && isVip -> {
                    stopTimersAndPolling()
                    showActivationSuccessDialog()
                }
                status == "WAITING_VERIFICATION" -> {
                    binding.layoutProofSubmission.visibility = View.GONE
                    binding.tvWaitingVerificationInfo.visibility = View.VISIBLE
                    if (manualTrigger) {
                        Toast.makeText(requireContext(), "Menunggu verifikasi admin.", Toast.LENGTH_SHORT).show()
                    }
                }
                status == "REJECTED" || status == "EXPIRED" || status == "REFUNDED" -> {
                    stopTimersAndPolling()
                    val msg = reason ?: "Transaksi berstatus $status. Silakan buat transaksi baru."
                    Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
                }
                manualTrigger -> {
                    val msg = if (!error.isNullOrBlank()) error else "Status transaksi: $status"
                    Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showActivationSuccessDialog() {
        val planLabel = PremiumManager.getPlanDisplayLabel()
        val expiry = PremiumManager.getExpiryDisplayText()
        AlertDialog.Builder(requireContext())
            .setTitle("Pembayaran Terverifikasi • VIP Aktif!")
            .setMessage("Status Anda kini aktif: $planLabel ($expiry).")
            .setPositiveButton("Mulai Menonton") { d, _ ->
                d.dismiss()
                onActivatedCallback?.invoke()
                dismiss()
            }
            .setCancelable(false)
            .show()
    }

    private fun applyMethodCardStyle(card: MaterialCardView, selected: Boolean) {
        val ctx = requireContext()
        val strokeWidthPx = (resources.displayMetrics.density * (if (selected) 1.8f else 1f)).toInt()
        card.strokeWidth = strokeWidthPx
        card.strokeColor = ContextCompat.getColor(ctx, if (selected) R.color.cinema_primary else R.color.stroke_card)
        card.setCardBackgroundColor(ContextCompat.getColor(ctx, if (selected) R.color.bg_surface_elevated else R.color.bg_surface))
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun formatRupiah(amount: Int): String {
        val fmt = NumberFormat.getNumberInstance(Locale("id", "ID"))
        return "Rp ${fmt.format(amount)}"
    }

    private fun stopTimersAndPolling() {
        countdownTimer?.cancel()
        countdownTimer = null
        pollingJob?.cancel()
        pollingJob = null
    }

    override fun onDestroyView() {
        stopTimersAndPolling()
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "PremiumBottomSheetFragment"

        fun newInstance(onActivated: (() -> Unit)? = null): PremiumBottomSheetFragment {
            return PremiumBottomSheetFragment().apply {
                onActivatedCallback = onActivated
            }
        }

        fun show(fragmentManager: androidx.fragment.app.FragmentManager, onActivated: (() -> Unit)? = null) {
            newInstance(onActivated).show(fragmentManager, TAG)
        }
    }
}

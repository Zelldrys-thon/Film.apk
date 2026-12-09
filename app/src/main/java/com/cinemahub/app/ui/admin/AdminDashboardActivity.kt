package com.cinemahub.app.ui.admin

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Bundle
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.cinemahub.app.R
import com.cinemahub.app.core.auth.UserManager
import com.cinemahub.app.core.premium.PremiumManager
import com.cinemahub.app.databinding.ActivityAdminDashboardBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AdminDashboardActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAdminDashboardBinding
    private var activeFilter = "ALL"
    private var serverOrders: List<PremiumManager.LocalTransaction>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        PremiumManager.init(this)

        // Proteksi ketat: hanya akun Google anindrazuhairm@gmail.com yang dapat mengakses
        if (!PremiumManager.isAdminUser(this)) {
            Toast.makeText(
                this,
                "Akses ditolak. Dashboard Admin hanya untuk akun ${PremiumManager.ADMIN_EMAIL}.",
                Toast.LENGTH_LONG
            ).show()
            finish()
            return
        }

        binding = ActivityAdminDashboardBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val adminEmail = UserManager.getInstance(this).getUser()?.email ?: PremiumManager.ADMIN_EMAIL
        binding.tvAdminIdentity.text = "Admin: $adminEmail"

        val savedKey = PremiumManager.getSavedAdminKey()
        if (savedKey.isNotBlank()) {
            binding.etAdminApiKey.setText(savedKey)
            loadOrdersFromServer(savedKey)
        }

        setupListeners()
        refreshDashboard()
    }

    private fun setupListeners() {
        binding.btnBackAdmin.setOnClickListener { finish() }
        binding.btnRefreshAdmin.setOnClickListener {
            val key = binding.etAdminApiKey.text.toString().trim()
            if (key.isNotBlank()) {
                loadOrdersFromServer(key)
            } else {
                refreshDashboard()
            }
            Toast.makeText(this, "Data dashboard diperbarui.", Toast.LENGTH_SHORT).show()
        }
        binding.btnLoadServerAdmin.setOnClickListener {
            val key = binding.etAdminApiKey.text.toString().trim()
            if (key.isBlank()) {
                Toast.makeText(this, "Masukkan ADMIN_API_KEY server", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            PremiumManager.saveAdminKey(key)
            loadOrdersFromServer(key)
        }

        binding.btnQuickActivateVip.setOnClickListener {
            val msg = PremiumManager.activateVipManualAdmin("VIP_30")
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            refreshDashboard()
        }

        binding.btnQuickRevokeVip.setOnClickListener {
            PremiumManager.revokeVipManualAdmin()
            Toast.makeText(this, "Status VIP perangkat dicabut.", Toast.LENGTH_SHORT).show()
            refreshDashboard()
        }

        binding.btnGenerateVoucher.setOnClickListener { showGenerateVoucherDialog() }

        binding.chipGroupTxFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            activeFilter = when (checkedIds.firstOrNull()) {
                R.id.chipFilterWaiting -> "WAITING"
                R.id.chipFilterPaid -> "PAID"
                R.id.chipFilterRejected -> "REJECTED"
                else -> "ALL"
            }
            renderTransactions()
        }
    }

    private fun refreshDashboard() {
        val orders = PremiumManager.getAllLocalOrders()
        val waitingCount = orders.count { it.status == "WAITING_VERIFICATION" || it.status == "PENDING" }
        val paidOrders = orders.filter { it.status == "PAID" }
        val totalRevenue = paidOrders.sumOf { it.amount }

        binding.tvStatWaiting.text = waitingCount.toString()
        binding.tvStatPaid.text = paidOrders.size.toString()
        binding.tvStatRevenue.text = formatRupiah(totalRevenue)

        val isVip = PremiumManager.isPremium(this)
        binding.tvAdminVipStatus.text = if (isVip) {
            "Status VIP Perangkat: AKTIF (${PremiumManager.getPlanDisplayLabel()} • ${PremiumManager.getExpiryDisplayText()})"
        } else {
            "Status VIP Perangkat: Gratis (Non-VIP)"
        }

        renderTransactions()
        renderPackages()
        renderVouchers()
    }

    private fun loadOrdersFromServer(adminKey: String) {
        binding.tvAdminIdentity.text = "Memuat transaksi dari server..."
        PremiumManager.fetchBackendOrdersAdmin(adminKey) { ok, orders, err ->
            if (isFinishing || isDestroyed) return@fetchBackendOrdersAdmin
            if (ok) {
                serverOrders = orders
                val adminEmail = UserManager.getInstance(this).getUser()?.email ?: PremiumManager.ADMIN_EMAIL
                binding.tvAdminIdentity.text = "Admin: $adminEmail • Terhubung ke Server"
                refreshDashboard()
            } else {
                Toast.makeText(this, "Server: ${err ?: "Gagal memuat"}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun renderTransactions() {
        binding.containerTransactions.removeAllViews()
        val all = serverOrders ?: PremiumManager.getAllLocalOrders()
        val filtered = when (activeFilter) {
            "WAITING" -> all.filter { it.status == "WAITING_VERIFICATION" || it.status == "PENDING" }
            "PAID" -> all.filter { it.status == "PAID" }
            "REJECTED" -> all.filter { it.status == "REJECTED" || it.status == "EXPIRED" || it.status == "REFUNDED" }
            else -> all
        }

        if (filtered.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "Belum ada transaksi pada filter ini."
                setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.text_muted))
                textSize = 13f
                setPadding(12, 24, 12, 24)
            }
            binding.containerTransactions.addView(emptyTv)
            return
        }

        val fmt = SimpleDateFormat("dd MMM HH:mm", Locale("id", "ID"))

        filtered.forEach { tx ->
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                radius = dp(14).toFloat()
                setCardBackgroundColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.bg_surface))
                strokeColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.stroke_card)
                strokeWidth = dp(1)
            }

            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }

            // Header row: Order ID + Status badge
            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val tvOrderId = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                text = "${tx.orderId} • ${fmt.format(Date(tx.createdAt))}"
                setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.text_primary))
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            val statusColor = when (tx.status) {
                "PAID" -> R.color.status_success
                "WAITING_VERIFICATION" -> R.color.vip_gold
                "REJECTED", "EXPIRED", "REFUNDED" -> R.color.status_error
                else -> R.color.cinema_accent
            }
            val tvStatus = TextView(this).apply {
                text = tx.status
                setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, statusColor))
                textSize = 11f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            topRow.addView(tvOrderId)
            topRow.addView(tvStatus)
            box.addView(topRow)

            // Plan & nominal
            val tvDetail = TextView(this).apply {
                text = "${tx.planName} • ${formatRupiah(tx.amount)} (${tx.method})"
                setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.text_secondary))
                textSize = 13f
                setPadding(0, dp(4), 0, 0)
            }
            box.addView(tvDetail)

            // Sender info if submitted
            if (tx.senderName.isNotBlank() || tx.referenceNote.isNotBlank()) {
                val tvSender = TextView(this).apply {
                    text = "Pengirim: ${tx.senderName.ifBlank { "-" }} | Catatan: ${tx.referenceNote.ifBlank { "-" }} | Klaim: ${formatRupiah(tx.claimedAmount)}"
                    setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.text_muted))
                    textSize = 12f
                    setPadding(0, dp(4), 0, 0)
                }
                box.addView(tvSender)
            }

            if (!tx.rejectionReason.isNullOrBlank()) {
                val tvReason = TextView(this).apply {
                    text = "Alasan Tolak: ${tx.rejectionReason}"
                    setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.status_error))
                    textSize = 12f
                    setPadding(0, dp(4), 0, 0)
                }
                box.addView(tvReason)
            }

            // Action buttons row
            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }

            if (!tx.proofBase64.isNullOrBlank()) {
                val btnProof = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = "Bukti"
                    textSize = 11f
                    isAllCaps = false
                    setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.cinema_accent))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        dp(36)
                    ).apply { marginEnd = dp(6) }
                    setOnClickListener { showProofDialog(tx.proofBase64) }
                }
                btnRow.addView(btnProof)
            }

            if (tx.status == "PENDING" || tx.status == "WAITING_VERIFICATION") {
                val btnApprove = MaterialButton(this).apply {
                    text = "Setujui"
                    textSize = 11f
                    isAllCaps = false
                    setBackgroundColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.status_success))
                    setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.text_primary))
                    layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(6) }
                    setOnClickListener {
                        val key = binding.etAdminApiKey.text.toString().trim()
                        if (serverOrders != null && key.isNotBlank() && !tx.orderId.startsWith("ORD-LOCAL-")) {
                            PremiumManager.confirmOrderBackendAdmin(key, tx.orderId) { _, msg ->
                                Toast.makeText(this@AdminDashboardActivity, msg, Toast.LENGTH_SHORT).show()
                                loadOrdersFromServer(key)
                            }
                        } else {
                            val (_, msg) = PremiumManager.approveOrderAdmin(tx.orderId)
                            Toast.makeText(this@AdminDashboardActivity, msg, Toast.LENGTH_SHORT).show()
                            refreshDashboard()
                        }
                    }
                }
                val btnReject = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = "Tolak"
                    textSize = 11f
                    isAllCaps = false
                    setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.status_error))
                    layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f)
                    setOnClickListener { showRejectDialog(tx.orderId) }
                }
                btnRow.addView(btnApprove)
                btnRow.addView(btnReject)
            } else if (tx.status == "PAID") {
                val btnRefund = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = "Tandai Refund"
                    textSize = 11f
                    isAllCaps = false
                    setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.status_error))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36))
                    setOnClickListener {
                        val (_, msg) = PremiumManager.refundOrderAdmin(tx.orderId)
                        Toast.makeText(this@AdminDashboardActivity, msg, Toast.LENGTH_SHORT).show()
                        refreshDashboard()
                    }
                }
                btnRow.addView(btnRefund)
            }

            if (btnRow.childCount > 0) {
                box.addView(btnRow)
            }
            card.addView(box)
            binding.containerTransactions.addView(card)
        }
    }

    private fun renderPackages() {
        binding.containerPackages.removeAllViews()
        PremiumManager.getLocalPlans().forEach { plan ->
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                radius = dp(12).toFloat()
                setCardBackgroundColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.bg_surface))
                strokeColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.stroke_card)
                strokeWidth = dp(1)
            }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val tvName = TextView(this).apply {
                text = "${plan.title} (${plan.status})"
                setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.text_primary))
                textSize = 13f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            val tvPrice = TextView(this).apply {
                text = "${plan.priceFormatted} • ${plan.durationDays} hari"
                setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.vip_gold))
                textSize = 12f
            }
            info.addView(tvName)
            info.addView(tvPrice)

            val btnEdit = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Edit"
                textSize = 11f
                isAllCaps = false
                setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.cinema_accent))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36))
                setOnClickListener { showEditPackageDialog(plan) }
            }

            row.addView(info)
            row.addView(btnEdit)
            card.addView(row)
            binding.containerPackages.addView(card)
        }
    }

    private fun renderVouchers() {
        binding.containerVouchers.removeAllViews()
        val vouchers = PremiumManager.listLocalVouchers()
        if (vouchers.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "Belum ada voucher lokal. Tekan '+ Buat Voucher' untuk membuat kode."
                setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.text_muted))
                textSize = 12f
                setPadding(12, 16, 12, 16)
            }
            binding.containerVouchers.addView(emptyTv)
            return
        }

        vouchers.forEach { v ->
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                radius = dp(12).toFloat()
                setCardBackgroundColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.bg_surface))
                strokeColor = ContextCompat.getColor(this@AdminDashboardActivity, R.color.stroke_card)
                strokeWidth = dp(1)
            }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val tvCode = TextView(this).apply {
                text = v.code
                setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.text_primary))
                textSize = 13f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            val tvMeta = TextView(this).apply {
                text = "${v.planType} (${v.durationDays} hari) • ${if (v.isUsed) "TERPAKAI" else "TERSEDIA"}"
                setTextColor(
                    ContextCompat.getColor(
                        this@AdminDashboardActivity,
                        if (v.isUsed) R.color.text_muted else R.color.status_success
                    )
                )
                textSize = 11f
            }
            info.addView(tvCode)
            info.addView(tvMeta)

            val btnCopy = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Salin"
                textSize = 11f
                isAllCaps = false
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply {
                    marginEnd = dp(6)
                }
                setOnClickListener {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("VIP Voucher", v.code))
                    Toast.makeText(this@AdminDashboardActivity, "Kode ${v.code} disalin.", Toast.LENGTH_SHORT).show()
                }
            }

            val btnDel = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Hapus"
                textSize = 11f
                isAllCaps = false
                setTextColor(ContextCompat.getColor(this@AdminDashboardActivity, R.color.status_error))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34))
                setOnClickListener {
                    PremiumManager.revokeLocalVoucher(v.code)
                    refreshDashboard()
                }
            }

            row.addView(info)
            row.addView(btnCopy)
            row.addView(btnDel)
            card.addView(row)
            binding.containerVouchers.addView(card)
        }
    }

    private fun showProofDialog(base64: String) {
        try {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (bmp == null) {
                Toast.makeText(this, "Gambar bukti tidak dapat dibaca.", Toast.LENGTH_SHORT).show()
                return
            }
            val iv = ImageView(this).apply {
                setImageBitmap(bmp)
                adjustViewBounds = true
                setPadding(dp(12), dp(12), dp(12), dp(12))
            }
            AlertDialog.Builder(this)
                .setTitle("Bukti Pembayaran")
                .setView(iv)
                .setPositiveButton("Tutup", null)
                .show()
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal memuat bukti: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showRejectDialog(orderId: String) {
        val input = EditText(this).apply {
            hint = "Contoh: Nominal transfer tidak sesuai"
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        AlertDialog.Builder(this)
            .setTitle("Tolak Transaksi $orderId")
            .setView(input)
            .setPositiveButton("Tolak") { _, _ ->
                val reason = input.text.toString().trim()
                val key = binding.etAdminApiKey.text.toString().trim()
                if (serverOrders != null && key.isNotBlank() && !orderId.startsWith("ORD-LOCAL-")) {
                    PremiumManager.rejectOrderBackendAdmin(key, orderId, reason) { _, msg ->
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                        loadOrdersFromServer(key)
                    }
                } else {
                    val (_, msg) = PremiumManager.rejectOrderAdmin(orderId, reason)
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    refreshDashboard()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showEditPackageDialog(plan: PremiumManager.VipPlan) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        val etPrice = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(plan.priceAmount.toString())
            hint = "Harga (Rupiah)"
        }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@AdminDashboardActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("ACTIVE", "INACTIVE")
            )
            setSelection(if (plan.status == "INACTIVE") 1 else 0)
        }
        container.addView(etPrice)
        container.addView(spinner)

        AlertDialog.Builder(this)
            .setTitle("Edit ${plan.title}")
            .setView(container)
            .setPositiveButton("Simpan") { _, _ ->
                val price = etPrice.text.toString().toIntOrNull() ?: plan.priceAmount
                val status = spinner.selectedItem.toString()
                PremiumManager.updateLocalPlanAdmin(plan.id, price, status)
                Toast.makeText(this, "Paket ${plan.title} diperbarui.", Toast.LENGTH_SHORT).show()
                refreshDashboard()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showGenerateVoucherDialog() {
        val plans = PremiumManager.getLocalPlans()
        val titles = plans.map { "${it.title} (${it.priceFormatted})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Pilih Paket untuk Voucher")
            .setItems(titles) { _, which ->
                val selected = plans[which]
                val voucher = PremiumManager.generateLocalVoucher(selected.id)
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("VIP Voucher", voucher.code))
                Toast.makeText(
                    this,
                    "Voucher ${voucher.code} dibuat & disalin!",
                    Toast.LENGTH_LONG
                ).show()
                refreshDashboard()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun formatRupiah(amount: Int): String {
        val nf = NumberFormat.getNumberInstance(Locale("in", "ID"))
        return "Rp ${nf.format(amount)}"
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

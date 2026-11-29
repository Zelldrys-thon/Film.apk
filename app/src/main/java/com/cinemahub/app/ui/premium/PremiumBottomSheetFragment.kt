package com.cinemahub.app.ui.premium

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.cinemahub.app.core.analytics.AnalyticsManager
import com.cinemahub.app.core.premium.PremiumManager
import com.cinemahub.app.databinding.DialogPremiumUpgradeBinding
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import java.net.URLEncoder

class PremiumBottomSheetFragment : BottomSheetDialogFragment() {

    private var _binding: DialogPremiumUpgradeBinding? = null
    private val binding get() = _binding!!

    var onActivatedCallback: (() -> Unit)? = null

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

        val deviceId = AnalyticsManager.getAnonymousId()
        binding.tvUserDeviceId.text = deviceId
        binding.tvBcaNumber.text = PremiumManager.BCA_ACCOUNT_NO

        binding.btnPremiumClose.setOnClickListener {
            dismiss()
        }

        binding.btnCopyBca.setOnClickListener {
            copyToClipboard("No Rekening BCA", PremiumManager.BCA_ACCOUNT_NO)
            Toast.makeText(requireContext(), "Nomor rekening BCA ${PremiumManager.BCA_ACCOUNT_NO} disalin!", Toast.LENGTH_SHORT).show()
        }

        binding.btnCopyDeviceId.setOnClickListener {
            copyToClipboard("Device ID CinemaHub", deviceId)
            Toast.makeText(requireContext(), "Device ID disalin!", Toast.LENGTH_SHORT).show()
        }

        binding.btnSendWaProof.setOnClickListener {
            openWhatsAppChat(deviceId)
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
                if (!isAdded) return@redeemVoucher
                binding.btnRedeemVoucher.isEnabled = true
                binding.pbRedeemLoading.visibility = View.GONE

                if (success) {
                    AlertDialog.Builder(requireContext())
                        .setTitle("👑 Selamat!")
                        .setMessage("Perangkat Anda kini resmi berstatus CINEMAHUB VIP Seumur Hidup!\n\nSemua fitur eksklusif 1080p, Unlimited Watchlist, dan Notifikasi Rilis telah aktif.")
                        .setPositiveButton("Mulai Menonton") { d, _ ->
                            d.dismiss()
                            onActivatedCallback?.invoke()
                            dismiss()
                        }
                        .setCancelable(false)
                        .show()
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

    private fun copyToClipboard(label: String, text: String) {
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(label, text)
        clipboard.setPrimaryClip(clip)
    }

    private fun openWhatsAppChat(deviceId: String) {
        try {
            val msg = "Halo Admin CinemaHub, saya sudah transfer Rp 10.000 ke BCA Sri Busono Wati untuk aktivasi VIP Seumur Hidup.\n\n📱 Device ID saya: $deviceId\n\nMohon dikirimkan kode lisensi / vouchernya. Terima kasih!"
            val encodedMsg = URLEncoder.encode(msg, "UTF-8")
            val waUrl = "https://wa.me/6288216166515?text=$encodedMsg"

            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(waUrl))
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "Tidak dapat membuka WhatsApp. Silakan hubungi nomor manual: 088216166515", Toast.LENGTH_LONG).show()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "PremiumBottomSheetFragment"

        fun newInstance(onActivated: (() -> Unit)? = null): PremiumBottomSheetFragment {
            return PremiumBottomSheetFragment().apply {
                this.onActivatedCallback = onActivated
            }
        }
    }
}

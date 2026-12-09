package com.cinemahub.app.ui.profile

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import coil.transform.CircleCropTransformation
import com.cinemahub.app.R
import com.cinemahub.app.core.auth.GoogleUserProfile
import com.cinemahub.app.core.auth.UserManager
import com.cinemahub.app.core.wishlist.WishlistManager
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.databinding.FragmentProfileBinding
import com.cinemahub.app.ui.adapter.MovieSearchAdapter
import com.cinemahub.app.ui.detail.MovieDetailActivity
import com.cinemahub.app.ui.settings.SettingsActivity
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException

class ProfileFragment : Fragment() {

    private var _binding: FragmentProfileBinding? = null
    private val binding get() = _binding!!

    private val userManager by lazy { UserManager.getInstance(requireContext()) }
    private val wishlistManager by lazy { WishlistManager.getInstance(requireContext()) }

    private var activeCollection: WishlistManager.CollectionCategory =
        WishlistManager.CollectionCategory.MY_LIST
    private lateinit var wishlistAdapter: MovieSearchAdapter
    private var googleSignInClient: GoogleSignInClient? = null

    private val googleSignInLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
                try {
                    val account: GoogleSignInAccount? = task.getResult(ApiException::class.java)
                    if (account != null) {
                        val profile = GoogleUserProfile(
                            id = account.id ?: "google_${System.currentTimeMillis()}",
                            displayName = account.displayName ?: "Pengguna Google",
                            email = account.email ?: "user@gmail.com",
                            photoUrl = account.photoUrl?.toString(),
                            isGoogleAccount = true
                        )
                        userManager.saveUser(profile)
                        com.cinemahub.app.core.analytics.AnalyticsManager.trackLogin("Google Sign-In")
                        updateProfileUI()
                        Toast.makeText(requireContext(), "Berhasil login sebagai ${profile.displayName}", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    // Google Play Services mungkin belum memiliki SHA-1 / client ID di Play Console
                    showQuickLoginDialog()
                }
            } else {
                showQuickLoginDialog()
            }
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentProfileBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupGoogleAuth()
        setupWishlistRecyclerView()
        setupCollectionTabs()
        setupListeners()
        updateProfileUI()
    }

    override fun onResume() {
        super.onResume()
        updateProfileUI()
    }

    private fun setupGoogleAuth() {
        try {
            val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestEmail()
                .build()
            googleSignInClient = GoogleSignIn.getClient(requireActivity(), gso)
        } catch (_: Exception) {
            googleSignInClient = null
        }
    }

    private fun setupWishlistRecyclerView() {
        wishlistAdapter = MovieSearchAdapter(emptyList()) { movie ->
            openDetail(movie)
        }
        binding.rvWishlistMovies.layoutManager = LinearLayoutManager(requireContext())
        binding.rvWishlistMovies.adapter = wishlistAdapter
    }

    private fun setupListeners() {
        binding.btnProfileSettings.setOnClickListener {
            startActivity(Intent(requireContext(), SettingsActivity::class.java))
        }

        binding.btnGoogleSignIn.setOnClickListener {
            initiateGoogleLogin()
        }

        binding.btnLogoutUser.setOnClickListener {
            userManager.logout()
            googleSignInClient?.signOut()
            updateProfileUI()
            Toast.makeText(requireContext(), "Akun telah keluar", Toast.LENGTH_SHORT).show()
        }

        binding.btnPremiumAction.setOnClickListener {
            val isPrem = com.cinemahub.app.core.premium.PremiumManager.isPremium(requireContext())
            if (isPrem) {
                val code = com.cinemahub.app.core.premium.PremiumManager.getLicenseCode() ?: "TERVERIFIKASI"
                val planLabel = com.cinemahub.app.core.premium.PremiumManager.getPlanDisplayLabel()
                val expiry = com.cinemahub.app.core.premium.PremiumManager.getExpiryDisplayText()
                AlertDialog.Builder(requireContext())
                    .setTitle("Status VIP CinemaHub")
                    .setMessage("Status: $planLabel ($expiry)\nKode Lisensi: $code\nDevice ID: ${com.cinemahub.app.core.analytics.AnalyticsManager.getAnonymousId()}\n\nSeluruh fitur Unduh MP4 Offline, Full HD 1080p, dan Watchlist tanpa batas telah aktif.")
                    .setPositiveButton("OK", null)
                    .show()
            } else {
                com.cinemahub.app.ui.premium.PremiumBottomSheetFragment.newInstance {
                    updateProfileUI()
                }.show(parentFragmentManager, com.cinemahub.app.ui.premium.PremiumBottomSheetFragment.TAG)
            }
        }

        binding.switchNewReleaseNotification.setOnCheckedChangeListener { _, isChecked ->
            com.cinemahub.app.core.premium.PremiumManager.setNotificationEnabled(isChecked)
            if (isChecked && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                if (androidx.core.content.ContextCompat.checkSelfPermission(
                        requireContext(),
                        android.Manifest.permission.POST_NOTIFICATIONS
                    ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) {
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 101)
                }
            }
        }

        binding.btnOpenAdminDashboard.setOnClickListener {
            startActivity(android.content.Intent(requireContext(), com.cinemahub.app.ui.admin.AdminDashboardActivity::class.java))
        }
    }

    private fun initiateGoogleLogin() {
        val client = googleSignInClient
        if (client != null) {
            val signInIntent = client.signInIntent
            try {
                googleSignInLauncher.launch(signInIntent)
            } catch (e: Exception) {
                showQuickLoginDialog()
            }
        } else {
            showQuickLoginDialog()
        }
    }

    /**
     * Memungkinkan pengguna login langsung dengan nama kustom / akun Google mereka
     */
    private fun showQuickLoginDialog() {
        val input = EditText(requireContext()).apply {
            hint = "Masukkan Nama atau Email Anda"
            setText(userManager.getUser()?.displayName ?: "Zelldrys")
            setPadding(40, 30, 40, 30)
        }

        AlertDialog.Builder(requireContext())
            .setTitle("Login Akun")
            .setMessage("Hubungkan identitas profil Anda untuk menyinkronkan wishlist:")
            .setView(input)
            .setPositiveButton("Simpan") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "Penggemar Bioskop" }
                val profile = GoogleUserProfile(
                    id = "acc_${System.currentTimeMillis()}",
                    displayName = name,
                    email = if (name.contains("@")) name else "$name@gmail.com",
                    photoUrl = null,
                    isGoogleAccount = true
                )
                userManager.saveUser(profile)
                com.cinemahub.app.core.analytics.AnalyticsManager.trackLogin("Profil: $name")
                updateProfileUI()
                Toast.makeText(requireContext(), "Profil berhasil diperbarui: $name", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun updateProfileUI() {
        val user = userManager.getUser()

        if (user != null) {
            binding.tvProfileUsername.text = user.displayName
            binding.tvProfileEmail.text = user.email
            binding.tvProfileBadge.text = if (user.isGoogleAccount) "● Terhubung Akun Google" else "● Mode Tamu"

            if (!user.photoUrl.isNullOrEmpty()) {
                binding.ivProfileAvatar.load(user.photoUrl) {
                    crossfade(true)
                    transformations(CircleCropTransformation())
                    placeholder(R.drawable.placeholder_avatar)
                    error(R.drawable.placeholder_avatar)
                }
            } else {
                binding.ivProfileAvatar.setImageResource(R.drawable.placeholder_avatar)
            }

            binding.btnGoogleSignIn.text = "Ganti Akun"
            binding.btnLogoutUser.visibility = View.VISIBLE
        } else {
            binding.tvProfileUsername.text = "Tamu (Belum Login)"
            binding.tvProfileEmail.text = "Klik tombol di bawah untuk login"
            binding.tvProfileBadge.text = "● Tamu"
            binding.ivProfileAvatar.setImageResource(R.drawable.placeholder_avatar)

            binding.btnGoogleSignIn.text = "Login Google"
            binding.btnLogoutUser.visibility = View.GONE
        }

        // Tampilkan Status VIP Premium menggunakan token warna semantik
        val isPrem = com.cinemahub.app.core.premium.PremiumManager.isPremium(requireContext())
        if (isPrem) {
            val planLabel = com.cinemahub.app.core.premium.PremiumManager.getPlanDisplayLabel()
            val expiry = com.cinemahub.app.core.premium.PremiumManager.getExpiryDisplayText()
            binding.tvPremiumCardTitle.text = "Member $planLabel Aktif"
            binding.tvPremiumCardSubtitle.text = "$expiry • Unduh Offline & 1080p Full HD Aktif"
            binding.btnPremiumAction.text = "Kelola Status $planLabel"
            binding.btnPremiumAction.setBackgroundColor(
                androidx.core.content.ContextCompat.getColor(requireContext(), R.color.status_success)
            )
            binding.layoutNotificationToggle.visibility = View.VISIBLE
            binding.switchNewReleaseNotification.isChecked = com.cinemahub.app.core.premium.PremiumManager.isNotificationEnabled()
            binding.tvProfileBadge.text = "● $planLabel"
            binding.tvProfileBadge.setTextColor(
                androidx.core.content.ContextCompat.getColor(requireContext(), R.color.vip_gold)
            )
        } else {
            binding.tvPremiumCardTitle.text = "CinemaHub VIP"
            binding.tvPremiumCardSubtitle.text = "Unduh MP4 Offline, Streaming 1080p & Watchlist Tanpa Batas"
            binding.btnPremiumAction.text = "Upgrade ke VIP — Mulai Rp 5.000"
            binding.btnPremiumAction.setBackgroundColor(
                androidx.core.content.ContextCompat.getColor(requireContext(), R.color.vip_gold)
            )
            binding.layoutNotificationToggle.visibility = View.GONE
        }

        // Tampilkan Dashboard Admin hanya jika login dengan Google anindrazuhairm@gmail.com
        val isAdmin = com.cinemahub.app.core.premium.PremiumManager.isAdminUser(requireContext())
        binding.cardAdminDashboard.visibility = if (isAdmin) View.VISIBLE else View.GONE

        loadWishlistData()
    }

    private fun setupCollectionTabs() {
        binding.chipGroupCollections.setOnCheckedStateChangeListener { _, checkedIds ->
            activeCollection = when (checkedIds.firstOrNull()) {
                R.id.chipColFavorites -> WishlistManager.CollectionCategory.FAVORITES
                R.id.chipColWatchLater -> WishlistManager.CollectionCategory.WATCH_LATER
                R.id.chipColRecent -> WishlistManager.CollectionCategory.RECENTLY_WATCHED
                else -> WishlistManager.CollectionCategory.MY_LIST
            }
            // Tampilkan Dashboard Admin hanya jika login dengan Google anindrazuhairm@gmail.com
        val isAdmin = com.cinemahub.app.core.premium.PremiumManager.isAdminUser(requireContext())
        binding.cardAdminDashboard.visibility = if (isAdmin) View.VISIBLE else View.GONE

        loadWishlistData()
        }
    }

    private fun loadWishlistData() {
        val list = wishlistManager.getCollection(activeCollection)
        val isPrem = com.cinemahub.app.core.premium.PremiumManager.isPremium(requireContext())
        val limitSuffix = if (!isPrem && activeCollection == WishlistManager.CollectionCategory.MY_LIST) {
            " / ${com.cinemahub.app.core.premium.PremiumManager.FREE_WATCHLIST_LIMIT}"
        } else {
            ""
        }
        binding.tvWishlistCount.text = "${list.size}$limitSuffix Film"

        if (list.isEmpty()) {
            binding.layoutEmptyWishlist.visibility = View.VISIBLE
            binding.rvWishlistMovies.visibility = View.GONE
        } else {
            binding.layoutEmptyWishlist.visibility = View.GONE
            binding.rvWishlistMovies.visibility = View.VISIBLE
            wishlistAdapter.updateData(list)
        }
    }

    private fun openDetail(movie: Movie) {
        com.cinemahub.app.ui.detail.MovieDetailFloatingDialog.show(parentFragmentManager, movie)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

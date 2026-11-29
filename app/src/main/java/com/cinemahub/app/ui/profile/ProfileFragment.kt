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
        setupListeners()
        updateProfileUI()
    }

    override fun onResume() {
        super.onResume()
        loadWishlistData()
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
                AlertDialog.Builder(requireContext())
                    .setTitle("👑 Status VIP CinemaHub")
                    .setMessage("Perangkat Anda berstatus AKTIF VIP Seumur Hidup.\n\nKode Lisensi: $code\nDevice ID: ${com.cinemahub.app.core.analytics.AnalyticsManager.getAnonymousId()}\n\nSemua hak akses Full HD 1080p, Watchlist & Lanjut Menonton tanpa batas telah aktif!")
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

        // Tampilkan Status VIP Premium
        val isPrem = com.cinemahub.app.core.premium.PremiumManager.isPremium(requireContext())
        if (isPrem) {
            binding.tvPremiumCardTitle.text = "👑 Member CinemaHub VIP Aktif"
            binding.tvPremiumCardSubtitle.text = "Status: Seumur Hidup (1080p FHD & Unlimited Aktif)"
            binding.btnPremiumAction.text = "Perangkat Ini Berstatus VIP Seumur Hidup ✓"
            binding.btnPremiumAction.setBackgroundColor(0xFF10B981.toInt())
            binding.layoutNotificationToggle.visibility = View.VISIBLE
            binding.switchNewReleaseNotification.isChecked = com.cinemahub.app.core.premium.PremiumManager.isNotificationEnabled()
            binding.tvProfileBadge.text = "👑 VIP Seumur Hidup"
            binding.tvProfileBadge.setTextColor(0xFFFBBF24.toInt())
        } else {
            binding.tvPremiumCardTitle.text = "CinemaHub VIP Seumur Hidup"
            binding.tvPremiumCardSubtitle.text = "Streaming 1080p FHD, Watchlist Tanpa Batas, & Rilis Baru"
            binding.btnPremiumAction.text = "Upgrade ke VIP — Rp 10.000 (Seumur Hidup)"
            binding.btnPremiumAction.setBackgroundColor(0xFFFBBF24.toInt())
            binding.layoutNotificationToggle.visibility = View.GONE
        }

        loadWishlistData()
    }

    private fun loadWishlistData() {
        val list = wishlistManager.getWishlist()
        val isPrem = com.cinemahub.app.core.premium.PremiumManager.isPremium(requireContext())
        val limitSuffix = if (isPrem) "" else " / ${com.cinemahub.app.core.premium.PremiumManager.FREE_WATCHLIST_LIMIT}"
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
        val intent = Intent(requireContext(), MovieDetailActivity::class.java).apply {
            putExtra(MovieDetailActivity.EXTRA_MOVIE_ID, movie.id)
        }
        startActivity(intent)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

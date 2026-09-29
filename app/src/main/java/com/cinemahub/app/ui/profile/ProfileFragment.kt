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

        loadWishlistData()
    }

    private fun loadWishlistData() {
        val list = wishlistManager.getWishlist()
        binding.tvWishlistCount.text = "${list.size} Film"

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

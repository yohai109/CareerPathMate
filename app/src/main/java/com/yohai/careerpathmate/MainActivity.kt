package com.yohai.careerpathmate

import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.ui.setupWithNavController
import com.yohai.careerpathmate.auth.AuthService
import com.yohai.careerpathmate.auth.AuthSessionState
import com.yohai.careerpathmate.databinding.ActivityMainBinding
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.screens.account.AccountNavigationPolicy
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    @Inject
    lateinit var workspaceManager: WorkspaceManager

    @Inject
    lateinit var authService: AuthService

    private val binding: ActivityMainBinding by lazy { ActivityMainBinding.inflate(layoutInflater) }
    private var navController: NavController? = null
    private var handledCallbackUri: String? = null
    private var restoredWorkspaceId: String? = null
    private var restoredWorkspaceChecked = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(binding.root)

        restoredWorkspaceId = savedInstanceState?.getString(KEY_ACTIVE_WORKSPACE_ID)
        restoredWorkspaceChecked = restoredWorkspaceId == null

        var initialPadding: Rect? = null
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, windowInsets ->
            val insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            val base = initialPadding ?: Rect(
                view.paddingLeft,
                view.paddingTop,
                view.paddingRight,
                view.paddingBottom
            ).also { initialPadding = it }
            // Edge-to-edge: keep the whole app clear of system bars on every side,
            // including landscape cutouts, gesture navigation and multi-window.
            view.updatePadding(
                left = base.left + insets.left,
                top = base.top + insets.top,
                right = base.right + insets.right,
                bottom = base.bottom + insets.bottom
            )
            WindowInsetsCompat.CONSUMED
        }

        setSupportActionBar(binding.toolbar)

        val controller = (
                supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as? NavHostFragment
                )?.navController
        navController = controller
        controller?.let { navController ->
            binding.toolbar.setupWithNavController(navController)

            var lastWorkspaceId = restoredWorkspaceId
                ?: workspaceManager.current().workspace.id
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    workspaceManager.active.collect { token ->
                        val activeWorkspaceId = token.workspace.id
                        if (activeWorkspaceId != lastWorkspaceId) {
                            lastWorkspaceId = activeWorkspaceId
                            // Account-specific screens, dialogs and job ids belong to the
                            // previous workspace. Return to the tracker home before the new
                            // rows are shown, including a switch that happened while stopped.
                            navController.popBackStack(R.id.jobsListFragment, false)
                        }
                    }
                }
            }

            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    authService.sessionState.collect { sessionState ->
                        if (sessionState == AuthSessionState.Loading ||
                            restoredWorkspaceChecked
                        ) {
                            return@collect
                        }
                        restoredWorkspaceChecked = true
                        // A restored navigation stack may contain another account's job or
                        // settings screen. If the verified session did not reopen that same
                        // workspace, drop the stack before it can render.
                        if (AccountNavigationPolicy.requiresReset(
                                restoredWorkspaceId,
                                workspaceManager.current().workspace.id
                            )
                        ) {
                            navController.popBackStack(R.id.jobsListFragment, false)
                        }
                    }
                }
            }
        }

        handledCallbackUri = savedInstanceState?.getString(KEY_HANDLED_CALLBACK_URI)
        val openedAuthCallback = handleAuthIntent(intent)
        val showingAuthCallback = navController?.currentDestination?.id == R.id.authCallbackFragment

        if (!openedAuthCallback && !showingAuthCallback) {
            lifecycleScope.launch {
                authService.restoreSession()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAuthIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        handledCallbackUri?.let { outState.putString(KEY_HANDLED_CALLBACK_URI, it) }
        outState.putString(
            KEY_ACTIVE_WORKSPACE_ID,
            workspaceManager.current().workspace.id
        )
        super.onSaveInstanceState(outState)
    }

    private fun handleAuthIntent(intent: Intent?): Boolean {
        val data = intent?.data ?: return false
        if (data.host != AUTH_CALLBACK_HOST || data.scheme != BuildConfig.AUTH_REDIRECT_SCHEME) {
            return false
        }

        val rawUri = data.toString()
        if (rawUri == handledCallbackUri) return false
        handledCallbackUri = rawUri
        // Consume the launch data so a later activity recreation cannot replay the link.
        intent.data = null

        val controller = navController ?: return false
        if (controller.currentDestination?.id == R.id.authCallbackFragment) {
            controller.popBackStack(R.id.authCallbackFragment, true)
        }
        controller.navigate(
            R.id.authCallbackFragment,
            bundleOf(ARG_CALLBACK_URI to rawUri)
        )
        return true
    }

    fun setToolbarTitle(newTitle: String) {
        supportActionBar?.title = newTitle
    }

    fun setToolbarTitle(@StringRes newTitle: Int) {
        supportActionBar?.setTitle(newTitle)
    }

    private companion object {
        const val AUTH_CALLBACK_HOST = "auth-callback"
        const val ARG_CALLBACK_URI = "callbackUri"
        const val KEY_HANDLED_CALLBACK_URI = "handled_auth_callback_uri"
        const val KEY_ACTIVE_WORKSPACE_ID = "active_workspace_id"
    }
}

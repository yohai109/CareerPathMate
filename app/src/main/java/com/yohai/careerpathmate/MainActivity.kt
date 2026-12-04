package com.yohai.careerpathmate

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.ui.setupWithNavController
import com.yohai.careerpathmate.databinding.ActivityMainBinding
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    @Inject
    lateinit var workspaceManager: WorkspaceManager

    private val binding: ActivityMainBinding by lazy { ActivityMainBinding.inflate(layoutInflater) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(binding.root)
        
        var initialPadding: Int? = null
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, windowInsets ->
            val insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            if (initialPadding == null) {
                initialPadding = binding.root.paddingTop
            }
            binding.root.updatePadding(top = (initialPadding ?: 0) + insets.top)
            windowInsets
        }
        
        setSupportActionBar(binding.toolbar)

        val controller = (
                supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as? NavHostFragment
                )?.navController
        controller?.let { navController ->
            binding.toolbar.setupWithNavController(navController)

            var lastWorkspace = workspaceManager.current().workspace
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    workspaceManager.active.collect { token ->
                        if (token.workspace != lastWorkspace) {
                            lastWorkspace = token.workspace
                            // Account-specific screens, dialogs and job ids belong to the
                            // previous workspace. Return to the tracker home before the new
                            // rows are shown, including a switch that happened while stopped.
                            navController.popBackStack(R.id.jobsListFragment, false)
                        }
                    }
                }
            }
        }
    }

    fun setToolbarTitle(newTitle: String) {
        supportActionBar?.title = newTitle
    }

    fun setToolbarTitle(@StringRes newTitle: Int){
        supportActionBar?.setTitle(newTitle)
    }
}
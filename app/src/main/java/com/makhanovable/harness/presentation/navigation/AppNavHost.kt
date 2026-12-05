package com.makhanovable.harness.presentation.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.makhanovable.harness.domain.repository.SettingsRepository
import com.makhanovable.harness.presentation.main.MainScreen
import com.makhanovable.harness.presentation.onboarding.OnboardingScreen
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

object Routes {
    const val ONBOARDING = "onboarding"
    const val MAIN = "main"
}

@HiltViewModel
class RootViewModel @Inject constructor(settings: SettingsRepository) : ViewModel() {
    /** Null until settings are loaded, so the wrong screen never flashes. */
    val startDestination: StateFlow<String?> = settings.settings
        .map { if (it.onboardingCompleted) Routes.MAIN else Routes.ONBOARDING }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
}

@Composable
fun AppNavHost(viewModel: RootViewModel = hiltViewModel()) {
    val start by viewModel.startDestination.collectAsStateWithLifecycle()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        // Only the first loaded value picks the start screen; later changes navigate explicitly.
        val startDestination = androidx.compose.runtime.remember(start != null) { start }
        if (startDestination == null) {
            Box(Modifier.fillMaxSize())
            return@Surface
        }
        val navController = rememberNavController()
        NavHost(navController, startDestination = startDestination) {
            composable(Routes.ONBOARDING) {
                OnboardingScreen(
                    onDone = {
                        navController.navigate(Routes.MAIN) {
                            popUpTo(navController.graph.id) { inclusive = true }
                        }
                    },
                )
            }
            composable(Routes.MAIN) {
                MainScreen(onOpenSettings = { navController.navigate(Routes.ONBOARDING) })
            }
        }
    }
}

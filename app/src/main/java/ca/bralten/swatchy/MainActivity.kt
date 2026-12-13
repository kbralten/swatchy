package ca.bralten.swatchy

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import ca.bralten.swatchy.ui.SwatchyViewModel
import ca.bralten.swatchy.ui.theme.SwatchyTheme
import ca.bralten.swatchy.ui.viewfinder.ViewfinderScreen

class MainActivity : ComponentActivity() {

    private val viewModel: SwatchyViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        setContent {
            val lifecycleOwner = LocalLifecycleOwner.current
            val permissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { granted ->
                viewModel.onCameraPermissionChanged(granted, lifecycleOwner)
            }

            LaunchedEffect(Unit) {
                val granted = ContextCompat.checkSelfPermission(
                    this@MainActivity,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
                viewModel.onCameraPermissionChanged(granted, lifecycleOwner)
                if (!granted) {
                    permissionLauncher.launch(Manifest.permission.CAMERA)
                }
            }

            SwatchyTheme {
                ViewfinderScreen(
                    viewModel = viewModel,
                    onRequestCameraPermission = {
                        permissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                )
            }
        }
    }
}

package com.github.nrfr.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.github.nrfr.R
import com.github.nrfr.manager.PrivilegeBackend
import com.github.nrfr.manager.ShizukuState

@Composable
fun ShizukuNotReadyScreen(
    shizukuState: ShizukuState,
    hasSuBinary: Boolean,
    isProbingRoot: Boolean,
    onRequestShizukuPermission: () -> Unit,
    onRecheck: () -> Unit,
    onUseRoot: () -> Unit
) {
    val context = LocalContext.current

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                painter = painterResource(id = R.drawable.ic_launcher_foreground),
                contentDescription = stringResource(R.string.app_icon_desc),
                modifier = Modifier.size(80.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.shizuku_required_title),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(12.dp))

            val bodyRes = when (shizukuState) {
                ShizukuState.NOT_INSTALLED -> R.string.shizuku_status_not_installed
                ShizukuState.NOT_RUNNING -> R.string.shizuku_status_not_running
                ShizukuState.PERMISSION_DENIED, ShizukuState.READY -> R.string.shizuku_status_permission_denied
            }
            Text(
                text = stringResource(bodyRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(24.dp))

            when (shizukuState) {
                ShizukuState.NOT_INSTALLED -> {
                    Button(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse("https://github.com/RikkaApps/Shizuku/releases/latest")
                                    )
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.shizuku_action_download))
                    }
                }
                ShizukuState.NOT_RUNNING -> {
                    Button(
                        onClick = {
                            val launch = context.packageManager
                                .getLaunchIntentForPackage(PrivilegeBackend.SHIZUKU_PACKAGE)
                            if (launch != null) {
                                context.startActivity(launch)
                            } else {
                                Toast.makeText(context, R.string.shizuku_not_installed_toast, Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.shizuku_action_open))
                    }
                }
                ShizukuState.PERMISSION_DENIED, ShizukuState.READY -> {
                    Button(
                        onClick = onRequestShizukuPermission,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.shizuku_action_grant))
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedButton(
                onClick = onRecheck,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.shizuku_action_recheck))
            }

            if (hasSuBinary) {
                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(16.dp))
                FilledTonalButton(
                    onClick = onUseRoot,
                    enabled = !isProbingRoot,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isProbingRoot) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.root_action_use))
                }
            }
        }
    }
}

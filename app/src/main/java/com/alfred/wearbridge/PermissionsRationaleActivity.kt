package com.alfred.wearbridge

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.config.ThemeMode
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton

/**
 * Privacy rationale screen required by Android Health Connect for both
 * `androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE` and the Android 14+
 * `android.intent.action.VIEW_PERMISSION_USAGE` (`HEALTH_PERMISSIONS`) entry point.
 */
class PermissionsRationaleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            WearBridgeTheme(themeMode = ThemeMode.SYSTEM) {
                HealthConnectRationaleScreen(onClose = { finish() })
            }
        }
    }
}

@Composable
private fun HealthConnectRationaleScreen(
    onClose: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Scaffold {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "WearBridge 健康连接隐私说明",
                style = type.heroTitle,
                color = colors.inkPrimary,
            )

            SurfaceCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "数据用途",
                        style = type.label,
                        color = colors.inkPrimary,
                    )
                    Text(
                        text = "WearBridge 仅在您手动启用「写入 Android Health Connect」并授予对应写入权限后，将本地三星健康导出的 Galaxy Watch 运动、睡眠、心率、血氧、体成分、血压、体温与最大摄氧量等数据写入系统 Health Connect，方便 Google Fit、Fitbit、Strava、Keep 等应用读取。",
                        style = type.cardSummary,
                        color = colors.inkSecondary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "本地处理与隐私承诺",
                        style = type.label,
                        color = colors.inkPrimary,
                    )
                    Text(
                        text = "所有健康数据转换与写入均在您的手机本地完成，WearBridge 不会上传、收集或向任何第三方服务器传输您的健康记录。您可随时在系统 Health Connect 权限管理中撤销全部或部分权限。",
                        style = type.cardSummary,
                        color = colors.inkSecondary,
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            TextButton(
                text = "我知道了",
                onClick = onClose,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}

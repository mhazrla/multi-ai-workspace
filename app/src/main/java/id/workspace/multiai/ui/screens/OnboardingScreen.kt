package id.workspace.multiai.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import id.workspace.multiai.core.AppLanguage
import id.workspace.multiai.core.AppSettings
import id.workspace.multiai.core.AppThemeId
import id.workspace.multiai.core.Strings

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(
    settings: AppSettings,
    onSelectLanguage: (AppLanguage) -> Unit,
    onSelectTheme: (AppThemeId) -> Unit,
    onAddFirstAccount: () -> Unit,
    onSkip: () -> Unit
) {
    val lang = settings.language
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = Strings.onboardingTitle(lang),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = Strings.onboardingSubtitle(lang),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(Modifier.height(24.dp))
        Text(
            text = Strings.languageLabel(lang),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = lang == AppLanguage.ID,
                onClick = { onSelectLanguage(AppLanguage.ID) },
                label = { Text("Indonesia") }
            )
            FilterChip(
                selected = lang == AppLanguage.EN,
                onClick = { onSelectLanguage(AppLanguage.EN) },
                label = { Text("English") }
            )
        }

        Spacer(Modifier.height(20.dp))
        Text(
            text = Strings.themeLabel(lang),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AppThemeId.entries.forEach { t ->
                FilterChip(
                    selected = settings.themeId == t,
                    onClick = { onSelectTheme(t) },
                    label = { Text(if (lang == AppLanguage.EN) t.labelEn else t.labelId) }
                )
            }
        }

        Spacer(Modifier.height(32.dp))
        Button(
            onClick = onAddFirstAccount,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Text(Strings.startFirstAccount(lang))
        }
        Spacer(Modifier.height(8.dp))
        TextButton(
            onClick = onSkip,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Text(Strings.skipToDashboard(lang))
        }
    }
}

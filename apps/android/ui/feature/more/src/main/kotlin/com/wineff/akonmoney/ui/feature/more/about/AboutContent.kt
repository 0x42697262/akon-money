package com.wineff.akonmoney.ui.feature.more.about

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.SettingsIcons
import com.wineff.akonmoney.ui.core.settings.widget.PreferenceGroupHeader
import com.wineff.akonmoney.ui.core.settings.widget.TextPreferenceWidget
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.more.R

private val LogoSize = 64.dp
private val LogoIconSize = 36.dp
private val LogoShape = RoundedCornerShape(18.dp)
private val LogoTopPadding = 32.dp

data class AboutVersion(val name: String, val code: Long)

private data class License(val name: Int, val detail: Int)

private val licenses =
    listOf(
        License(R.string.about_mihon, R.string.about_mihon_license),
        License(R.string.about_material_symbols, R.string.about_material_symbols_license),
        License(R.string.about_androidx, R.string.about_androidx_license),
        License(R.string.about_kotlin, R.string.about_kotlin_license),
        License(R.string.about_voyager, R.string.about_voyager_license),
        License(R.string.about_reorderable, R.string.about_reorderable_license),
        License(R.string.about_uniffi, R.string.about_uniffi_license),
        License(R.string.about_jna, R.string.about_jna_license),
        License(R.string.about_rusqlite, R.string.about_rusqlite_license),
        License(R.string.about_sqlite, R.string.about_sqlite_license),
        License(R.string.about_rates, R.string.about_rates_license),
    )

@Composable
fun AboutContent(version: AboutVersion, onBack: () -> Unit) {
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(title = stringResource(R.string.about_title), navigateUp = onBack, scrollBehavior = scrollBehavior)
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().testTag(TestTags.ABOUT_LIST), contentPadding = padding) {
            item { AboutHeader(version) }
            item { PreferenceGroupHeader(title = stringResource(R.string.about_licenses)) }
            items(licenses) { license ->
                TextPreferenceWidget(
                    title = stringResource(license.name),
                    subtitle = stringResource(license.detail),
                    icon = SettingsIcons.Gavel,
                )
            }
        }
    }
}

@Composable
private fun AboutHeader(version: AboutVersion) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = LogoTopPadding, bottom = MaterialTheme.padding.large),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(shape = LogoShape, color = MaterialTheme.colorScheme.primaryContainer) {
                Box(modifier = Modifier.size(LogoSize), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = AkonIcons.Payments,
                        contentDescription = null,
                        modifier = Modifier.size(LogoIconSize),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
            Text(
                text = stringResource(R.string.more_app_name),
                modifier = Modifier.padding(top = MaterialTheme.padding.medium),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = stringResource(R.string.about_version, version.name, version.code),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.about_tagline),
                modifier = Modifier.padding(
                    horizontal = MaterialTheme.padding.large,
                    vertical = MaterialTheme.padding.small,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        HorizontalDivider()
    }
}

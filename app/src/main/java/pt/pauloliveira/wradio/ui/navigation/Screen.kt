package pt.pauloliveira.wradio.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import pt.pauloliveira.wradio.R
import pt.pauloliveira.wradio.ui.common.HelpSection

sealed class Screen(
    val route: String,
    @StringRes val title: Int,
    val icon: ImageVector,
    val help: List<HelpSection>
) {
    object Explore : Screen(
        "explore", R.string.nav_explore, Icons.Default.Search,
        help = listOf(
            HelpSection(R.string.help_explore_search_title, R.string.help_explore_search_body),
            HelpSection(R.string.help_explore_web_title, R.string.help_explore_web_body),
            HelpSection(R.string.help_explore_import_title, R.string.help_explore_import_body)
        )
    )

    object MyRadio : Screen(
        "my_radio", R.string.nav_my_radio, Icons.Default.Radio,
        help = listOf(
            HelpSection(R.string.help_my_radios_play_title, R.string.help_my_radios_play_body),
            HelpSection(R.string.help_my_radios_sort_title, R.string.help_my_radios_sort_body),
            HelpSection(R.string.help_my_radios_auto_title, R.string.help_my_radios_auto_body)
        )
    )

    object Management : Screen(
        "management", R.string.nav_management, Icons.AutoMirrored.Filled.List,
        help = listOf(
            HelpSection(R.string.help_manage_add_title, R.string.help_manage_add_body),
            HelpSection(R.string.help_manage_edit_title, R.string.help_manage_edit_body)
        )
    )

    object Settings : Screen(
        "settings", R.string.nav_settings, Icons.Default.Settings,
        help = listOf(
            HelpSection(R.string.help_settings_playback_title, R.string.help_settings_playback_body),
            HelpSection(R.string.help_settings_data_title, R.string.help_settings_data_body),
            HelpSection(R.string.help_settings_about_title, R.string.help_settings_about_body)
        )
    )
}

package com.musicone

import androidx.compose.runtime.Composable

/** 冷启动默认页设置：下次进程新建时生效，切后台回来仍停在原页面。 */
@Composable
internal fun ColdStartPageSettings() {
    val selected = ExperiencePreferences.options.coldStartPage
    SettingsMenuRow(
        title = "冷启动默认页",
        value = selected.label,
        subtitle = "杀掉进程后重新打开时先进入这一页",
        options = ColdStartPage.entries.map { page ->
            PlaybackSettingsMenuOption(page.label, page == selected) {
                ExperiencePreferences.update(ExperiencePreferences.options.copy(coldStartPage = page))
            }
        },
    )
}

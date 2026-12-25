package com.infinitezerone.minibgm.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.infinitezerone.minibgm.R
import com.infinitezerone.minibgm.core.designsystem.component.BgmPillButton
import com.infinitezerone.minibgm.core.designsystem.component.BgmPillSize
import com.infinitezerone.minibgm.core.designsystem.component.BgmPillVariant
import com.infinitezerone.minibgm.core.designsystem.icon.BgmIcons
import com.infinitezerone.minibgm.core.designsystem.theme.BgmSpacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle

/** 宽屏 list-detail 的 Schedule 默认详情页：有内容可做，而不是一块空占位。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BgmScheduleOverview(
    onOpenSeasonalGuide: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenAssistant: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    // bgm.tv 播出时刻与排期全链路按 CST 计算，总览的「今天」必须同源（对齐 ScheduleViewModel 口径）
    val cstZone = ZoneId.of("Asia/Shanghai")
    // 当日锚定：本组件常驻宽屏详情位，跨午夜自动翻到新的一天
    val today by
        produceState(initialValue = LocalDate.now(cstZone), cstZone) {
            while (isActive) {
                val now = ZonedDateTime.now(cstZone)
                val nextDayStart = now.toLocalDate().plusDays(1).atStartOfDay(cstZone)
                delay(Duration.between(now, nextDayStart).toMillis() + 1_000)
                value = LocalDate.now(cstZone)
            }
        }
    val gradientEndY = with(LocalDensity.current) { 460.dp.toPx() }
    val dateText = stringResource(R.string.app_overview_today_date_format, today.monthValue, today.dayOfMonth)
    val weekdayText = today.dayOfWeek.getDisplayName(TextStyle.FULL, LocalLocale.current.platformLocale)
    val dateLabel = "$dateText · $weekdayText"

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors =
                            listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.055f),
                                MaterialTheme.colorScheme.surfaceContainerLowest,
                                MaterialTheme.colorScheme.surfaceContainerLowest,
                            ),
                        endY = gradientEndY,
                    ),
                ),
    ) {
        Column(
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = 840.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = BgmSpacing.xxxl, vertical = BgmSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(BgmSpacing.xl),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(BgmSpacing.xs)) {
                Text(
                    text = stringResource(R.string.app_overview_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = dateLabel,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.app_overview_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Text(
                text = stringResource(R.string.app_overview_quick_actions),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(BgmSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(BgmSpacing.sm),
            ) {
                BgmPillButton(
                    text = stringResource(R.string.app_overview_seasonal_guide),
                    icon = BgmIcons.CalendarBorder,
                    size = BgmPillSize.Compact,
                    variant = BgmPillVariant.Secondary,
                    onClick = onOpenSeasonalGuide,
                )
                BgmPillButton(
                    text = stringResource(R.string.app_overview_search),
                    icon = BgmIcons.SearchBorder,
                    size = BgmPillSize.Compact,
                    variant = BgmPillVariant.Secondary,
                    onClick = onOpenSearch,
                )
                if (onOpenAssistant != null) {
                    BgmPillButton(
                        text = stringResource(R.string.app_overview_assistant),
                        icon = BgmIcons.Assistant,
                        size = BgmPillSize.Compact,
                        variant = BgmPillVariant.Secondary,
                        onClick = onOpenAssistant,
                    )
                }
            }
        }
    }
}

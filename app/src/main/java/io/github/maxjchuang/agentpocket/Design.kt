package io.github.maxjchuang.agentpocket

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 40dp 圆形图标按钮（原型里的 .iconbtn）。 */
@Composable
fun RoundIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier.size(size).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** 状态图标：等待 = ? / 运行中 = 转圈 / 完成 = ✓ / 失败 = ! / 其他 = 小方块。 */
@Composable
fun StateIcon(state: String, size: Dp = 24.dp) {
    val color = StateColors.of(state)
    when (state) {
        "waiting" -> Box(
            Modifier.size(size).clip(CircleShape).background(color.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) { Text("?", color = color, fontSize = (size.value * 0.5f).sp, fontWeight = FontWeight.Bold) }
        "running" -> Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                modifier = Modifier.size(size * 0.62f),
                strokeWidth = 2.dp,
                color = color,
            )
        }
        "done" -> Box(
            Modifier.size(size).clip(CircleShape).background(color.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Check, contentDescription = null, tint = color, modifier = Modifier.size(size * 0.56f)) }
        "failed" -> Box(
            Modifier.size(size).clip(CircleShape).background(color.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center,
        ) { Text("!", color = color, fontSize = (size.value * 0.5f).sp, fontWeight = FontWeight.Bold) }
        else -> Box(
            Modifier.size(size).clip(CircleShape).background(color.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.size(size * 0.3f).clip(RoundedCornerShape(2.dp)).background(color)) }
    }
}

/** section 标题 + 计数。 */
@Composable
fun SectionHeader(title: String, count: Int? = null, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        if (count != null) {
            Spacer(Modifier.width(6.dp))
            Text(count.toString(), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 胶囊 chip（选中 = 黑底白字）。 */
@Composable
fun ChipPill(
    text: String,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val bg = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface
    val base = modifier
        .clip(RoundedCornerShape(50))
        .background(bg)
        .then(if (onClick != null) Modifier.clickable(enabled = enabled) { onClick() } else Modifier)
        .padding(horizontal = 12.dp, vertical = 7.dp)
    Text(text, color = if (enabled) fg else fg.copy(alpha = 0.4f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = base)
}

/** 分段控件（轨道 + 选中块）。 */
@Composable
fun ModeSegment(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.clip(RoundedCornerShape(999.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEach { (key, label) ->
            val on = key == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (on) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .clickable { onSelect(key) }
                    .padding(vertical = 7.dp, horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    fontSize = 13.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 顶栏：≡ + 主标题（当前 Agent）+ 可选搜索。与原型 .topbar（高 48、padding 2 10）对齐。 */
@Composable
fun AppTopBar(
    title: String,
    onMenu: (() -> Unit)? = null,
    onTitle: (() -> Unit)? = null,
    onSearch: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onMenu != null) {
            RoundIconButton(onClick = onMenu) {
                Icon(
                    Icons.Outlined.Menu,
                    contentDescription = "打开抽屉",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(21.dp),
                )
            }
        } else {
            Spacer(Modifier.width(40.dp))
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .then(if (onTitle != null) Modifier.clickable { onTitle() } else Modifier)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                if (onTitle != null) {
                    Icon(
                        Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "切换 Agent",
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        if (trailing != null) {
            trailing()
        } else if (onSearch != null) {
            RoundIconButton(onClick = onSearch) {
                Icon(
                    Icons.Outlined.Search,
                    contentDescription = "搜索",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp),
                )
            }
        } else {
            Spacer(Modifier.width(40.dp))
        }
    }
}

/** 电脑页的「终端 / 屏幕」分段（原型 .ctabs：圆角 14 轨道 + 圆角 11 选中块）。 */
@Composable
fun CTabs(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (key, label) ->
            val on = key == selected
            Surface(
                shape = RoundedCornerShape(11.dp),
                color = if (on) MaterialTheme.colorScheme.surface else Color.Transparent,
                shadowElevation = if (on) 1.dp else 0.dp,
                modifier = Modifier.weight(1f),
            ) {
                Box(Modifier.clickable { onSelect(key) }.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text(
                        label,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight(650),
                        color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** 空态（旧的 EmptyHint 保留兼容，这里只是更贴近原型的居中版）。 */
@Composable
fun EmptyState(title: String, sub: String? = null, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 56.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!sub.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f))
            }
        }
    }
}

/** 底部 Toast 胶囊（内容是 AppState.toast）。 */
@Composable
fun ToastOverlay(message: String?) {
    if (message == null) return
    Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp), contentAlignment = Alignment.BottomCenter) {
        Surface(shape = RoundedCornerShape(999.dp), color = MaterialTheme.colorScheme.onSurface) {
            Text(
                message,
                color = MaterialTheme.colorScheme.surface,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

/** 分节里的小字副标题。 */
@Composable
fun HintText(text: String, modifier: Modifier = Modifier) {
    Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

package nep.timeline.cfreezer.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nep.timeline.cfreezer.R
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Add
import top.yukonga.miuix.kmp.icon.extended.Remove
import top.yukonga.miuix.kmp.icon.extended.Sort
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import androidx.compose.foundation.shape.RoundedCornerShape

/**
 * Height of the resize grip's touch band.
 *
 * <p>Kept to a comfortable touch target but no larger: the visible bar is only 4dp, so every extra
 * dp of band reads as empty space between the last row and the card's bottom edge.
 */
private val GRIP_BAND_HEIGHT = 20.dp

/**
 * Edit-mode chrome for one dashboard card: drag handle, width toggle, remove, and the bottom-edge
 * resize grip.
 *
 * <p>Width is a discrete toggle rather than a drag because the grid has exactly two columns: a
 * continuous width would have to be snapped anyway, and a drag that snaps is worse than a control
 * that states what it will do.
 */
@Composable
fun HomeCardEditBar(
    spec: HomeCardSpec,
    placement: HomeCardLayout.Placement,
    onRemove: (String) -> Unit,
    onToggleSpan: (String) -> Unit,
    dragHandle: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            dragHandle()
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.home_card_edit_tip_drag),
                fontSize = 13.sp,
                color = colorScheme.onSurfaceVariantSummary,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Half <-> full. Kept as text so the current width is always readable.
            Text(
                text = if (placement.span == HomeCardLayout.SPAN_FULL) {
                    stringResource(R.string.home_card_width_full)
                } else {
                    stringResource(R.string.home_card_width_half)
                },
                fontSize = 13.sp,
                color = colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onToggleSpan(spec.id) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
            if (spec.removable) {
                IconButton(
                    onClick = { onRemove(spec.id) },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        imageVector = MiuixIcons.Remove,
                        contentDescription = stringResource(R.string.home_card_remove),
                        tint = colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

/**
 * The bottom-edge grip. Dragging it changes the card's height in ticks; the content above adapts by
 * rendering more preview rows (see {@link HomeCardLayout.previewRowsFor}), so a taller card shows
 * more data instead of more empty space.
 *
 * <p>Uses [Modifier.draggable] rather than a raw pointer-input gesture: the card sits inside a
 * scrolling fixed grid, and only the standard drag modifier takes part in the gesture
 * arbitration that lets a vertical drag on the grip win over the container's scroll.
 */
@Composable
fun CardResizeHandle(
    ticks: Int,
    onTicksChanged: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tickPx = with(LocalDensity.current) { HomeCardLayout.TICK_DP.dp.toPx() }
    val session = remember { ResizeDragSession() }
    val currentTicks by rememberUpdatedState(ticks)
    val currentOnTicksChanged by rememberUpdatedState(onTicksChanged)
    val state = rememberDraggableState { delta ->
        val next = session.dragBy(delta)
        if (next != currentTicks) {
            currentOnTicksChanged(next)
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(GRIP_BAND_HEIGHT)
            .draggable(
                state = state,
                orientation = Orientation.Vertical,
                onDragStarted = { session.start(currentTicks, tickPx) },
                onDragStopped = { session.end() },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(44.dp)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(colorScheme.onSurfaceVariantSummary.copy(alpha = 0.5f))
        )
    }
}

/**
 * A card shell shared by every home card.
 *
 * <p>The shell owns two guarantees that the resizing feature depends on:
 *
 * <ul>
 *   <li>the resize [handle] is always the card's last child, so it sits on the card's bottom edge
 *       at any height and can always be grabbed again;
 *   <li>the [content] is clipped to the space that remains above the handle, so a row that does not
 *       fit is cut off instead of spilling past the card's edge.
 * </ul>
 *
 * <p>Clipping rather than limiting the row count is deliberate: the row count the layout computes is
 * an estimate used for previews, and an estimate that is ever wrong must degrade to a missing row,
 * never to overlapping cards.
 */
@Composable
fun HomeCardShell(
    spec: HomeCardSpec,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    handle: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            // No row stretching in either mode: view mode sizes to its content (a fixed row height
            // produced a tall blank band under the last line), and edit mode gets an explicit height
            // from the grip so dragging one card never resizes its neighbour.
            .then(
                // Tap and long-press share one detector. Wiring the tap through the Card's own
                // onClick left the long-press to a second, competing detector, and the tap won:
                // long-pressing a card opened its detail page instead of starting edit mode.
                if (handle == null && (onClick != null || onLongPress != null)) {
                    Modifier.pointerInput(onClick, onLongPress) {
                        detectTapGestures(
                            onTap = { onClick?.invoke() },
                            onLongPress = { onLongPress?.invoke() },
                        )
                    }
                } else {
                    Modifier
                }
            ),
        colors = CardDefaults.defaultColors(),
    ) {
        CenteredHomeCardContent(handle = handle) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // Bottom spacing differs by mode: in view mode the last row sits directly against
                    // the card's edge, so it needs the same 12dp breathing room as the top. In edit
                    // mode the resize grip follows and contributes its own band, so a full 12dp there
                    // would double the gap under the last row.
                    .padding(
                        start = 14.dp,
                        end = 14.dp,
                        top = 12.dp,
                        bottom = if (handle == null) 12.dp else 4.dp,
                    ),
            ) {
                Text(
                    text = stringResource(spec.titleRes),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                )
                content()
            }
        }
    }
}

@Composable
fun CenteredHomeCardContent(
    handle: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val clipped = Modifier.fillMaxWidth().clipToBounds()
    if (handle == null) {
        Box(clipped) { content() }
        return
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        // The content is drawn at its natural height and clipped only when the caller constrains it
        // (edit mode's fixed box). No weight and no centring: either one turns leftover height into
        // empty space inside the card.
        Box(clipped) { content() }
        handle()
    }
}

/** The card title for shells that do not use [HomeCardShell]. */
@Composable
fun HomeCardTitle(spec: HomeCardSpec, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(spec.titleRes),
        fontSize = 15.sp,
        fontWeight = FontWeight.Medium,
        color = colorScheme.onSurface,
        modifier = modifier,
    )
}

/** The grip icon shown at the left of a card while edit mode is active. */
@Composable
fun ReorderHandleIcon(modifier: Modifier = Modifier) {
    Icon(
        imageVector = MiuixIcons.Sort,
        contentDescription = stringResource(R.string.home_card_drag_handle),
        tint = colorScheme.onSurfaceVariantSummary,
        modifier = modifier.size(20.dp),
    )
}

/**
 * The "add a card back" affordance shown while edit mode is active. Only cards that are currently
 * hidden are offered, so the control never lies about what it will do.
 */
@Composable
fun AddCardCard(
    visibleIds: Set<String>,
    onAdd: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hidden = HomeCards.specs.filter { it.id !in visibleIds }
    if (hidden.isEmpty()) {
        return
    }
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.defaultColors(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                text = stringResource(R.string.home_card_add),
                fontSize = MiuixTheme.textStyles.headline1.fontSize,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurface,
            )
            Spacer(Modifier.height(6.dp))
            for (spec in hidden) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onAdd(spec.id) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = MiuixIcons.Add,
                        contentDescription = null,
                        tint = colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(spec.titleRes),
                        fontSize = 15.sp,
                        color = colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/** Long-press detector used to enter edit mode from a normal card. */
fun Modifier.enterEditModeOnLongPress(enabled: Boolean, onLongPress: () -> Unit): Modifier =
    if (!enabled) {
        this
    } else {
        pointerInput(enabled) { detectTapGestures(onLongPress = { onLongPress() }) }
    }

/* SPDX-License-Identifier: Apache-2.0 */
/* Copyright 2026 OpenCineCam contributors */

package com.librestatic.opencinecam.capture

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.librestatic.opencinecam.CameraUiState
import com.librestatic.opencinecam.CaptureMode
import com.librestatic.opencinecam.R
import com.librestatic.opencinecam.ui.cineMarquee
import com.librestatic.opencinecam.ui.FitText
import com.librestatic.opencinecam.ui.HapticEvent
import com.librestatic.opencinecam.ui.LocalAppHaptics
import com.librestatic.opencinecam.ui.rememberMarqueeActive
import com.librestatic.opencinecam.ui.viewfinder.chromePanel
import kotlinx.coroutines.launch

/**
 * The six exposure slots under the viewfinder. Each mode has the same six places, so the
 * operator's thumb learns where shutter or focus is once: a slot the camera cannot drive stays in
 * place, greyed, and says why when tapped, instead of disappearing and shifting the rest.
 */
internal enum class CaptureSlot { RESOLUTION, FPS, INTERVAL, LENGTH, SHUTTER, ISO, EV, WB, FOCUS }

/**
 * RES always leads. Video, LOG and RAW video: RES · FPS · SHUTTER · ISO · WB · FOCUS. Stills: RES · SHUTTER ·
 * ISO · EV · WB · FOCUS. Time-lapse swaps FPS for the interval. Slow motion in a high-speed session
 * ([highSpeed]), which holds focus itself, swaps FOCUS for the take length; at a rate a regular
 * session records, focus stays drivable, so the row is the video one and takes are not bounded.
 */
internal fun captureSlots(mode: CaptureMode, highSpeed: Boolean = false): List<CaptureSlot> = when {
    mode == CaptureMode.TIME_LAPSE ->
        listOf(CaptureSlot.RESOLUTION, CaptureSlot.INTERVAL, CaptureSlot.SHUTTER, CaptureSlot.ISO, CaptureSlot.WB, CaptureSlot.FOCUS)
    mode == CaptureMode.SLOW_MOTION && highSpeed ->
        listOf(CaptureSlot.RESOLUTION, CaptureSlot.FPS, CaptureSlot.LENGTH, CaptureSlot.SHUTTER, CaptureSlot.ISO, CaptureSlot.WB)
    mode in CameraUiState.frameRateModes || mode == CaptureMode.SLOW_MOTION || mode == CaptureMode.RAW_VIDEO ->
        listOf(CaptureSlot.RESOLUTION, CaptureSlot.FPS, CaptureSlot.SHUTTER, CaptureSlot.ISO, CaptureSlot.WB, CaptureSlot.FOCUS)
    else -> listOf(CaptureSlot.RESOLUTION, CaptureSlot.SHUTTER, CaptureSlot.ISO, CaptureSlot.EV, CaptureSlot.WB, CaptureSlot.FOCUS)
}

/** Why a slot is greyed out. */
internal enum class SlotUnavailableReason { NOT_READY, SINGLE_RESOLUTION, HIGH_SPEED, NO_MANUAL_EXPOSURE, NO_EV, NIGHT_PHOTO }

/**
 * Whether a slot can be driven now. A high-speed session runs exposure, white balance and focus
 * itself, so only its size, rate and take length stay adjustable. With a single [resolutionChoices] the RES
 * slot is a placeholder that names the size ("12 MP"). A night photo ([nightPhoto]) runs through the
 * OEM extension, which sets size, exposure, white balance and focus itself, so every slot is held.
 */
internal fun captureSlotUnavailableReason(
    slot: CaptureSlot,
    cameraReady: Boolean,
    highSpeed: Boolean,
    manualIso: Boolean,
    manualShutter: Boolean,
    evSupported: Boolean,
    resolutionChoices: Int = 2,
    nightPhoto: Boolean = false,
): SlotUnavailableReason? = when {
    !cameraReady -> SlotUnavailableReason.NOT_READY
    nightPhoto -> SlotUnavailableReason.NIGHT_PHOTO
    slot == CaptureSlot.RESOLUTION && resolutionChoices < 2 -> SlotUnavailableReason.SINGLE_RESOLUTION
    highSpeed && slot !in highSpeedSlots ->
        SlotUnavailableReason.HIGH_SPEED
    slot == CaptureSlot.ISO && !manualIso -> SlotUnavailableReason.NO_MANUAL_EXPOSURE
    slot == CaptureSlot.SHUTTER && !manualShutter -> SlotUnavailableReason.NO_MANUAL_EXPOSURE
    slot == CaptureSlot.EV && !evSupported -> SlotUnavailableReason.NO_EV
    else -> null
}

private val highSpeedSlots = setOf(CaptureSlot.RESOLUTION, CaptureSlot.FPS, CaptureSlot.INTERVAL, CaptureSlot.LENGTH)

/** The short cell title. */
internal fun CaptureSlot.labelRes(): Int = when (this) {
    CaptureSlot.RESOLUTION -> R.string.capture_slot_resolution
    CaptureSlot.FPS -> R.string.capture_slot_fps
    CaptureSlot.INTERVAL -> R.string.capture_slot_interval
    CaptureSlot.LENGTH -> R.string.capture_slot_length
    CaptureSlot.SHUTTER -> R.string.capture_slot_shutter
    CaptureSlot.ISO -> R.string.capture_slot_iso
    CaptureSlot.EV -> R.string.capture_slot_ev
    CaptureSlot.WB -> R.string.capture_slot_wb
    CaptureSlot.FOCUS -> R.string.capture_slot_focus
}

/** The full name, for screen readers and tooltips. */
internal fun CaptureSlot.nameRes(): Int = when (this) {
    CaptureSlot.RESOLUTION -> R.string.capture_slot_resolution_name
    CaptureSlot.FPS -> R.string.capture_slot_fps_name
    CaptureSlot.INTERVAL -> R.string.capture_slot_interval_name
    CaptureSlot.LENGTH -> R.string.capture_slot_length_name
    CaptureSlot.SHUTTER -> R.string.capture_slot_shutter_name
    CaptureSlot.ISO -> R.string.capture_slot_iso_name
    CaptureSlot.EV -> R.string.capture_slot_ev_name
    CaptureSlot.WB -> R.string.capture_slot_wb_name
    CaptureSlot.FOCUS -> R.string.capture_slot_focus_name
}

internal fun SlotUnavailableReason.textRes(): Int = when (this) {
    SlotUnavailableReason.NOT_READY -> R.string.capture_slot_reason_not_ready
    SlotUnavailableReason.SINGLE_RESOLUTION -> R.string.capture_slot_reason_single_resolution
    SlotUnavailableReason.HIGH_SPEED -> R.string.capture_slot_reason_high_speed
    SlotUnavailableReason.NO_MANUAL_EXPOSURE -> R.string.capture_slot_reason_no_manual
    SlotUnavailableReason.NO_EV -> R.string.capture_slot_reason_no_ev
    SlotUnavailableReason.NIGHT_PHOTO -> R.string.capture_slot_reason_night
}

/**
 * One slot as drawn: [label] is the short cell title ("ISO"), [name] the spoken and tooltip name,
 * [detail] an optional second value (the focus distance, "HS" in a high-speed session), [note] a
 * disclosure about the value ("Camera uses ISO 143 (requested 126)"): spoken, shown in the tooltip
 * and under the value in the inspector rows, never in the compact strip's label.
 */
internal data class CaptureSlotModel(
    val slot: CaptureSlot,
    val label: String,
    val name: String,
    val value: String,
    val detail: String? = null,
    val unavailableReason: String? = null,
    val shortcut: ShortcutAction? = null,
    val note: String? = null,
)

private val SlotShape = RoundedCornerShape(10.dp)

/** The slots across the deck of the compact and stacked layouts: six equal cells, never scrolling. */
@Composable
internal fun CaptureSlotStrip(
    slots: List<CaptureSlotModel>,
    active: CaptureSlot?,
    onSelect: (CaptureSlot) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(SlotShape)
            .background(colors.surfaceContainerHigh.chromePanel())
            .border(1.dp, colors.outlineVariant, SlotShape)
            .testTag("capture-slot-strip"),
    ) {
        slots.forEachIndexed { index, model ->
            if (index > 0) Box(Modifier.width(1.dp).fillMaxHeight().padding(vertical = 10.dp).background(colors.outlineVariant))
            SlotCell(model, model.slot == active, onSelect, Modifier.weight(1f).height(56.dp), stacked = true)
        }
    }
}

/** The slots as one column, for the end column of the side-rail layout. Scrolls only if the window is shorter than six cells. */
@Composable
internal fun CaptureSlotColumn(
    slots: List<CaptureSlotModel>,
    active: CaptureSlot?,
    onSelect: (CaptureSlot) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .clip(SlotShape)
            .background(colors.surfaceContainerHigh.chromePanel())
            .border(1.dp, colors.outlineVariant, SlotShape)
            .verticalScroll(rememberScrollState())
            .testTag("capture-slot-column"),
    ) {
        slots.forEachIndexed { index, model ->
            if (index > 0) Box(Modifier.fillMaxWidth().height(1.dp).padding(horizontal = 10.dp).background(colors.outlineVariant))
            SlotCell(model, model.slot == active, onSelect, Modifier.fillMaxWidth().height(56.dp), stacked = true)
        }
    }
}

/** The slots as labelled rows, for the inspector: the name on the left, the value and its detail on the right. */
@Composable
internal fun CaptureSlotRows(
    slots: List<CaptureSlotModel>,
    active: CaptureSlot?,
    onSelect: (CaptureSlot) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .fillMaxWidth()
            .clip(SlotShape)
            .background(colors.surfaceContainerHigh.chromePanel())
            .border(1.dp, colors.outlineVariant, SlotShape)
            .testTag("capture-slot-rows"),
    ) {
        slots.forEachIndexed { index, model ->
            if (index > 0) Box(Modifier.fillMaxWidth().height(1.dp).padding(horizontal = 12.dp).background(colors.outlineVariant))
            SlotCell(model, model.slot == active, onSelect, Modifier.fillMaxWidth().heightIn(min = 56.dp), stacked = false)
        }
    }
}

/**
 * One slot. Its label and value stay plain text so the cell reads as "ISO, AUTO"; the active slot
 * is marked by amber, not by a selected state, which belongs to the mode wheel alone. A greyed slot
 * still answers a tap, with a tooltip saying why; a long press shows the name and its shortcut.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun SlotCell(
    model: CaptureSlotModel,
    active: Boolean,
    onSelect: (CaptureSlot) -> Unit,
    modifier: Modifier,
    stacked: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val tooltipState = rememberTooltipState()
    val scope = rememberCoroutineScope()
    val haptics = LocalAppHaptics.current
    val available = model.unavailableReason == null
    val title = keyHint(model.name, model.shortcut)
    val labelColor = if (available) colors.onSurfaceVariant else colors.onSurfaceVariant.copy(alpha = 0.6f)
    val valueColor = when {
        !available -> colors.onSurface.copy(alpha = 0.45f)
        active -> colors.primary
        else -> colors.onSurface
    }
    CaptureTooltip(title, model.unavailableReason ?: model.note, modifier, tooltipState) {
        val cell = Modifier
            .combinedClickable(
                role = Role.Button,
                onClick = {
                    haptics.perform(if (available) HapticEvent.Select else HapticEvent.Rejected)
                    if (available) onSelect(model.slot) else scope.launch { tooltipState.show() }
                },
                onLongClick = { scope.launch { tooltipState.show() } },
            )
            .semantics { (model.unavailableReason ?: model.note)?.let { stateDescription = it } }
            .testTag("capture-slot-${model.slot.name.lowercase()}")
        if (stacked) Column(
            cell.fillMaxSize().padding(horizontal = 2.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            SlotLabel(model.label + if (model.detail != null && model.slot != CaptureSlot.FOCUS) " · ${model.detail}" else "", labelColor)
            SlotValue(model.value, valueColor, TextAlign.Center)
            if (active) Box(Modifier.padding(top = 2.dp).width(18.dp).height(2.dp).background(colors.primary))
        } else Row(
            cell.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (active) Box(Modifier.width(3.dp).height(24.dp).background(colors.primary))
            Column(Modifier.weight(1f)) {
                FitText(model.name, color = colors.onSurface, fontSize = 14.sp, maxLines = 1)
                // The strip's short code helps only where it differs from the name: "WB", not "SHUTTER".
                if (!model.label.equals(model.name, ignoreCase = true)) SlotLabel(model.label, labelColor, TextAlign.Start)
            }
            Column(horizontalAlignment = Alignment.End) {
                SlotValue(model.value, valueColor, TextAlign.End)
                model.detail?.let { Text(it, color = labelColor, fontSize = 12.sp, maxLines = 1) }
                // Narrow enough to wrap rather than squeeze the name; the cell's state description already speaks it.
                model.note?.let {
                    Text(it, Modifier.widthIn(max = 150.dp).clearAndSetSemantics {}, color = labelColor, fontSize = 12.sp,
                        lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
                }
            }
        }
    }
}

@Composable
private fun SlotLabel(text: String, color: Color, align: TextAlign = TextAlign.Center) {
    val style = TextStyle(color = color, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.4.sp, textAlign = align)
    @Composable
    fun Stepped() = BasicText(
        text,
        style = style,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = SLOT_LABEL_MIN_SP.sp, maxFontSize = 12.sp),
    )
    if (!rememberMarqueeActive()) {
        Stepped()
        return
    }
    // The size steps down first; only a label too wide even at the smallest size scrolls, at that size.
    val measurer = rememberTextMeasurer()
    BoxWithConstraints {
        val smallest = style.copy(fontSize = SLOT_LABEL_MIN_SP.sp)
        val fits = constraints.maxWidth == Constraints.Infinity ||
            measurer.measure(text, smallest, softWrap = false, maxLines = 1).size.width <= constraints.maxWidth
        if (fits) Stepped()
        else BasicText(text, Modifier.cineMarquee(), style = smallest, softWrap = false, maxLines = 1)
    }
}

private const val SLOT_LABEL_MIN_SP = 10

/** Values stay between 14 and 16 sp: the size steps down before a value such as 1/8000 is cut. */
@Composable
private fun SlotValue(text: String, color: Color, align: TextAlign) {
    BasicText(
        text,
        style = TextStyle(color = color, fontSize = 16.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, textAlign = align),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = 16.sp),
    )
}

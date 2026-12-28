package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.descriptor.SectionReading
import io.github.johnnycube.pock8s.domain.model.DescribedRelation
import io.github.johnnycube.pock8s.domain.model.NotLookedUp
import io.github.johnnycube.pock8s.domain.model.RelationLimits
import io.github.johnnycube.pock8s.domain.model.RelationState
import io.github.johnnycube.pock8s.domain.model.RelationTarget
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescribedObject
import io.github.johnnycube.pock8s.feature.detail.generated.Res
import io.github.johnnycube.pock8s.feature.detail.generated.descriptor_group_note
import io.github.johnnycube.pock8s.feature.detail.generated.descriptor_group_note_yours
import io.github.johnnycube.pock8s.feature.detail.generated.descriptor_heading_mark
import io.github.johnnycube.pock8s.feature.detail.generated.descriptor_unread
import io.github.johnnycube.pock8s.feature.detail.generated.relation_cut
import io.github.johnnycube.pock8s.feature.detail.generated.relation_cut_page
import io.github.johnnycube.pock8s.feature.detail.generated.relation_cut_size
import io.github.johnnycube.pock8s.feature.detail.generated.relation_forbidden
import io.github.johnnycube.pock8s.feature.detail.generated.relation_found
import io.github.johnnycube.pock8s.feature.detail.generated.relation_kind_of
import io.github.johnnycube.pock8s.feature.detail.generated.relation_missing
import io.github.johnnycube.pock8s.feature.detail.generated.relation_none
import io.github.johnnycube.pock8s.feature.detail.generated.relation_not_allowed
import io.github.johnnycube.pock8s.feature.detail.generated.relation_open
import io.github.johnnycube.pock8s.feature.detail.generated.relation_resolving
import io.github.johnnycube.pock8s.feature.detail.generated.relation_shown
import io.github.johnnycube.pock8s.feature.detail.generated.relation_unreachable
import io.github.johnnycube.pock8s.feature.detail.generated.relation_unreadable
import io.github.johnnycube.pock8s.feature.detail.generated.section_annotations
import io.github.johnnycube.pock8s.feature.detail.generated.section_conditions
import io.github.johnnycube.pock8s.feature.detail.generated.section_data
import io.github.johnnycube.pock8s.feature.detail.generated.section_finalizers
import io.github.johnnycube.pock8s.feature.detail.generated.section_health
import io.github.johnnycube.pock8s.feature.detail.generated.section_labels
import io.github.johnnycube.pock8s.feature.detail.generated.section_metadata
import io.github.johnnycube.pock8s.feature.detail.generated.section_owners
import io.github.johnnycube.pock8s.feature.detail.generated.section_relations
import io.github.johnnycube.pock8s.feature.detail.generated.section_spec
import io.github.johnnycube.pock8s.feature.detail.generated.section_status
import io.github.johnnycube.pock8s.feature.detail.generated.value_of
import io.github.johnnycube.pock8s.ui.access.CopyCheckLabel
import io.github.johnnycube.pock8s.ui.access.missingPermissionText
import io.github.johnnycube.pock8s.ui.chips.RowAction
import io.github.johnnycube.pock8s.ui.descriptor.DescriptorBadge
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.text.ExpandableUntrustedText
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

internal const val DESCRIPTOR_BADGE_TAG = "detail-descriptor-badge"
internal const val DESCRIPTOR_GROUP_TAG = "detail-descriptor-group"
internal const val RELATIONS_TAG = "detail-relations"

internal fun relationTargetTag(relation: String, index: Int): String = "relation:$relation:$index"

/**
 * What the kind's descriptor adds to the overview, at its top, so a drill to an object's managed objects opens with its
 * relations in view.
 *
 * A broken or mismatched descriptor is the banner, which says the generic overview follows. An applied one is one framed
 * group, headed by its badge (its name and where it comes from) and a line that says the group is the descriptor's: its
 * sections and relations never stand among the app's own sections, and each heading of theirs carries the descriptor's
 * mark; one that is spelled as an app section (Status, Spec, …) also says it is the descriptor's. Every word of a
 * descriptor or a cluster here (a section's name, a label, a value, a relation's name, a target's name, a kind not
 * allowed) goes through UntrustedText. Each target shows its state in place, in words, never by colour or mark alone; a
 * forbidden one names the permission and offers its command.
 */
internal fun LazyListScope.descriptorItems(
    described: DescribedObject,
    layout: LayoutClass,
    check: (MissingPermission) -> String?,
    onIntent: (DetailIntent) -> Unit,
    onCopy: (String) -> Unit,
) {
    when (described.comfort) {
        KindComfort.None -> Unit
        is KindComfort.Applied -> item(key = "descriptor") { DescriptorGroup(described, layout, check, onIntent, onCopy) }
        else -> item(key = "descriptor-badge") {
            DescriptorBadge(described.comfort, Modifier.padding(top = 8.dp).testTag(DESCRIPTOR_BADGE_TAG))
        }
    }
}

@Composable
private fun DescriptorGroup(
    described: DescribedObject,
    layout: LayoutClass,
    check: (MissingPermission) -> String?,
    onIntent: (DetailIntent) -> Unit,
    onCopy: (String) -> Unit,
) {
    val colors = Pock8sTheme.colors
    val fromUser = (described.comfort as? KindComfort.Applied)?.entry?.origin == DescriptorOrigin.USER
    val appTitles = appSectionTitles()
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .border(1.dp, colors.line, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag(DESCRIPTOR_GROUP_TAG),
    ) {
        DescriptorBadge(described.comfort, Modifier.testTag(DESCRIPTOR_BADGE_TAG))
        Text(
            stringResource(if (fromUser) Res.string.descriptor_group_note_yours else Res.string.descriptor_group_note),
            Modifier.padding(start = 24.dp, top = 2.dp),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
        )
        if (described.unread) Muted(stringResource(Res.string.descriptor_unread))
        described.sections.forEach { section -> Section(section, appTitles, fromUser) }
        if (described.relations.isNotEmpty()) {
            DescriptorHeading(
                stringResource(Res.string.section_relations),
                appTitles = emptySet(),
                fromUser = false,
                Modifier.testTag(RELATIONS_TAG),
                trusted = true,
            )
            described.relations.forEach { relation -> Relation(relation, layout, appTitles, fromUser, check, onIntent, onCopy) }
        }
    }
}

/** The [HeadingClash.skeleton]s of the app's own section titles, as the screen spells them: a descriptor's like one is marked. */
@Composable
private fun appSectionTitles(): Set<String> = setOf(
    stringResource(Res.string.section_health),
    stringResource(Res.string.section_metadata),
    stringResource(Res.string.section_owners),
    stringResource(Res.string.section_labels, 0).substringBefore(" ("),
    stringResource(Res.string.section_annotations, 0).substringBefore(" ("),
    stringResource(Res.string.section_conditions),
    stringResource(Res.string.section_finalizers),
    stringResource(Res.string.section_spec),
    stringResource(Res.string.section_status),
    stringResource(Res.string.section_data),
    stringResource(Res.string.section_relations),
).mapTo(HashSet(), HeadingClash::skeleton)

@Composable
private fun Section(section: SectionReading, appTitles: Set<String>, fromUser: Boolean) {
    // A field the object does not have is left out, as elsewhere on the page, and a section with none of its fields too.
    val fields = section.entries.filter { it.value.isNotBlank() }
    if (fields.isEmpty()) return
    DescriptorHeading(section.name, appTitles, fromUser)
    fields.forEach { field ->
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            UntrustedText(
                field.label,
                Modifier.weight(0.45f),
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            ExpandableUntrustedText(
                field.value,
                collapsedLines = 4,
                of = stringResource(Res.string.value_of, field.label),
                modifier = Modifier.weight(0.55f),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun Relation(
    relation: DescribedRelation,
    layout: LayoutClass,
    appTitles: Set<String>,
    fromUser: Boolean,
    check: (MissingPermission) -> String?,
    onIntent: (DetailIntent) -> Unit,
    onCopy: (String) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) { DescriptorHeading(relation.name, appTitles, fromUser, small = true) }
        // Past a cap the rest are counted, never silently missing.
        if (relation.shown < relation.total) {
            Text(
                stringResource(Res.string.relation_shown, relation.shown, relation.total),
                style = MaterialTheme.typography.labelSmall,
                color = Pock8sTheme.colors.textMuted,
            )
        }
    }
    if (relation.targets.isEmpty()) {
        Muted(stringResource(Res.string.relation_none))
        return
    }
    // On an expanded window the targets stand two to a row; a narrower one keeps one column.
    val perRow = if (layout == LayoutClass.EXPANDED) 2 else 1
    relation.targets.withIndex().chunked(perRow).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { (position, target) ->
                RelationRow(target, Modifier.weight(1f).testTag(relationTargetTag(relation.name, position)), check, onIntent, onCopy)
            }
            if (row.size < perRow) Box(Modifier.weight(1f))
        }
    }
}

@Composable
private fun RelationRow(
    target: RelationTarget,
    modifier: Modifier,
    check: (MissingPermission) -> String?,
    onIntent: (DetailIntent) -> Unit,
    onCopy: (String) -> Unit,
) {
    val ref = target.ref
    val state = target.state
    val word = stateWord(state)
    val label = stringResource(Res.string.relation_open)
    val opens = if (ref != null && state == RelationState.Found) {
        Modifier.clickable(role = Role.Button, onClickLabel = label) { onIntent(DetailIntent.OpenRelation(ref)) }
    } else {
        Modifier
    }
    Column(
        modifier
            .heightIn(min = 48.dp)
            .then(opens)
            // The state is the last of the row's words.
            .semantics(mergeDescendants = true) {}
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StateMark(state)
            Column(Modifier.weight(1f)) {
                when {
                    ref != null -> {
                        UntrustedText(
                            "${ref.kind.kind}/${ref.name}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Pock8sTheme.colors.text,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        ref.namespace?.let {
                            UntrustedText(it, style = MaterialTheme.typography.labelSmall, color = Pock8sTheme.colors.textMuted)
                        }
                    }
                    // The object's own word for a kind: long or odd, so it folds and opens in full.
                    state is RelationState.NotAllowed -> ExpandableUntrustedText(
                        state.kind,
                        collapsedLines = 1,
                        of = stringResource(Res.string.relation_kind_of),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Pock8sTheme.colors.text,
                    )
                    else -> Unit
                }
                // A permission names the cluster's namespace and a failure its words: whole, as untrusted text.
                WholeUntrustedText(word, style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted)
            }
        }
        // Under the words, not beside them: a narrow column or large text keeps the name and the permission whole.
        (state as? RelationState.Forbidden)?.missing?.let(check)?.let { command ->
            RowAction(onClick = { onCopy(command) }, modifier = Modifier.padding(start = 24.dp)) {
                CopyCheckLabel(short = true, of = ref?.let { UntrustedString.of("${it.kind.kind}/${it.name}").visibleText })
            }
        }
    }
}

/**
 * The mark beside a target; the word under its name always says the state too. Found is the kind's mark, not a health
 * glyph: the lookup reads names only. Not looked up has a mark of its own, apart from a read that failed.
 */
@Composable
private fun StateMark(state: RelationState) {
    val muted = Pock8sTheme.colors.textMuted
    when (state) {
        RelationState.Found -> Icon(Pock8sIcons.Kind, contentDescription = null, tint = muted, modifier = Modifier.size(16.dp))
        is RelationState.Cut -> Icon(Pock8sIcons.More, contentDescription = null, tint = muted, modifier = Modifier.size(16.dp))
        RelationState.Resolving -> StatusGlyph(HealthState.PROGRESSING)
        RelationState.Missing -> StatusGlyph(HealthState.FAILED)
        is RelationState.Forbidden -> Icon(Pock8sIcons.Blocked, contentDescription = null, tint = muted, modifier = Modifier.size(16.dp))
        is RelationState.Unreachable -> StatusGlyph(HealthState.UNKNOWN)
        is RelationState.NotAllowed, RelationState.Unreadable -> StatusGlyph(HealthState.WARNING)
    }
}

@Composable
private fun stateWord(state: RelationState): String = when (state) {
    RelationState.Resolving -> stringResource(Res.string.relation_resolving)
    RelationState.Found -> stringResource(Res.string.relation_found)
    RelationState.Missing -> stringResource(Res.string.relation_missing)
    is RelationState.Forbidden -> stringResource(Res.string.relation_forbidden, missingPermissionText(state.missing))
    is RelationState.Unreachable -> stringResource(Res.string.relation_unreachable, failureText(state.failure))
    is RelationState.Cut -> when (state.why) {
        NotLookedUp.READS -> stringResource(Res.string.relation_cut, RelationLimits.MAX_READS)
        NotLookedUp.PAGE -> stringResource(Res.string.relation_cut_page, RelationLimits.PAGE)
        NotLookedUp.SIZE -> stringResource(Res.string.relation_cut_size)
    }
    is RelationState.NotAllowed -> stringResource(Res.string.relation_not_allowed)
    RelationState.Unreadable -> stringResource(Res.string.relation_unreadable)
}

/**
 * A heading inside the descriptor's group, with the descriptor's mark before it. A descriptor's name that looks like one
 * of the app's own section titles ([appTitles]), or a user's name in letters a look-alike fold cannot vouch for, also says
 * after it that it is the descriptor's ([HeadingClash]).
 */
@Composable
private fun DescriptorHeading(
    text: String,
    appTitles: Set<String>,
    fromUser: Boolean,
    modifier: Modifier = Modifier,
    small: Boolean = false,
    trusted: Boolean = false,
) {
    val colors = Pock8sTheme.colors
    val style = if (small) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleSmall
    Row(
        modifier.padding(top = if (small) 0.dp else 14.dp, bottom = 4.dp).semantics(mergeDescendants = true) { heading() },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Pock8sIcons.Kind, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(14.dp))
        if (trusted) {
            Text(text, style = style, color = colors.text)
        } else {
            UntrustedText(
                text,
                Modifier.weight(1f, fill = false),
                style = style,
                color = colors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (HeadingClash.clashes(text, appTitles, fromUser)) {
            Text(stringResource(Res.string.descriptor_heading_mark), style = MaterialTheme.typography.labelSmall, color = colors.textMuted)
        }
    }
}

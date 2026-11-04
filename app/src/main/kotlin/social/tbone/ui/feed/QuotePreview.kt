package social.tbone.ui.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import social.tbone.nostr.Event
import social.tbone.nostr.ProfileContent
import social.tbone.ui.theme.BonyColors
import social.tbone.ui.theme.BonyType
import social.tbone.ui.theme.appBorder
import social.tbone.ui.theme.appCornerShape

/**
 * The quoted note drawn inside the T-Post composer preview and on published
 * post previews.
 *
 * Deliberately smaller than a feed note card: T-Post never renders an
 * interactive timeline, so a quote only has to show who said it, the text, and
 * any attached media.
 */
@Composable
fun QuotedNoteCard(
    event: Event,
    profile: ProfileContent?,
    profiles: Map<String, ProfileContent> = emptyMap(),
    fullContent: Boolean = false,
) {
    val parsed = remember(event.id, event.content, profiles) { parseNoteContent(event.content, profiles) }
    val name = profile?.bestName ?: ("@" + event.pubkey.take(8))
    val shape = appCornerShape(MaterialTheme.shapes.small)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(BonyColors.SurfaceAlt, shape)
            .appBorder(1.dp, BonyColors.Rule)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.layout.Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(BonyColors.RuleStrong),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = name,
                style = BonyType.tag.copy(color = BonyColors.TextDim),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "quoted",
                style = BonyType.caption.copy(color = BonyColors.TextMute),
            )
        }
        if (parsed.text.isNotBlank()) {
            NoteBodyText(
                content = parsed.text,
                style = BonyType.bodyDim.copy(color = BonyColors.TextDim),
                maxLines = if (fullContent) Int.MAX_VALUE else 6,
                expandable = false,
                profiles = profiles,
            )
        }
        if (parsed.mediaItems.isNotEmpty()) {
            NoteMediaContent(mediaItems = parsed.mediaItems, modifier = Modifier.fillMaxWidth())
        }
    }
}

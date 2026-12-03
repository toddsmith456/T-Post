package social.tbone.ui.media.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderShared
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import social.tbone.media.FileCategory
import social.tbone.media.FileKinds
import social.tbone.ui.theme.BonyColors
import social.tbone.ui.theme.BonyType
import social.tbone.ui.theme.appCornerShape

/**
 * File-manager glyphs: every category the gallery can meet gets its own icon,
 * tint and short caps label, so a zip never looks like a PDF at a glance.
 */
object MediaFileGlyphs {

    fun iconFor(category: FileCategory): ImageVector = when (category) {
        FileCategory.IMAGE -> Icons.Outlined.Image
        FileCategory.VIDEO -> Icons.Outlined.Movie
        FileCategory.AUDIO -> Icons.Outlined.Audiotrack
        FileCategory.PDF -> Icons.Outlined.PictureAsPdf
        FileCategory.TEXT -> Icons.Outlined.Description
        FileCategory.CODE -> Icons.Outlined.Code
        FileCategory.ARCHIVE -> Icons.Outlined.Archive
        FileCategory.DOCUMENT -> Icons.Outlined.Article
        FileCategory.SPREADSHEET -> Icons.Outlined.TableChart
        FileCategory.PRESENTATION -> Icons.Outlined.Slideshow
        FileCategory.APK -> Icons.Outlined.Android
        FileCategory.FONT -> Icons.Outlined.TextFields
        FileCategory.DATA -> Icons.Outlined.DataObject
        FileCategory.GENERIC -> Icons.Outlined.InsertDriveFile
    }

    /** Tints stay inside the palette: accent for media, warn/danger for the rest. */
    fun tintFor(category: FileCategory): Color = when (category) {
        FileCategory.IMAGE, FileCategory.VIDEO -> BonyColors.Accent
        FileCategory.AUDIO -> BonyColors.Link
        FileCategory.PDF, FileCategory.ARCHIVE -> BonyColors.Warn
        FileCategory.DOCUMENT, FileCategory.SPREADSHEET, FileCategory.PRESENTATION -> BonyColors.Link
        FileCategory.CODE, FileCategory.DATA -> BonyColors.AccentDim
        FileCategory.APK -> BonyColors.Accent
        FileCategory.TEXT, FileCategory.FONT, FileCategory.GENERIC -> BonyColors.TextDim
    }
}

/**
 * The square "file tile" used in both the grid and the list: category icon over
 * its caps label, on a quiet surface with a hairline border.
 */
@Composable
fun FileGlyph(
    mime: String?,
    name: String?,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
) {
    val category = FileKinds.categoryOf(mime, name)
    val tint = MediaFileGlyphs.tintFor(category)
    val shape = appCornerShape(MaterialTheme.shapes.small)
    Box(
        modifier = modifier
            .size(size)
            .background(BonyColors.SurfaceAlt, shape),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = MediaFileGlyphs.iconFor(category),
                contentDescription = category.label,
                tint = tint,
                modifier = Modifier.size(size * 0.42f),
            )
            if (size >= 40.dp) {
                Text(
                    text = category.label,
                    style = BonyType.caption.copy(color = tint.copy(alpha = 0.85f)),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/**
 * Explorer-style folder tile icon used in both the grid and the list view.
 */
@Composable
fun FolderGlyph(
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
) {
    val shape = appCornerShape(MaterialTheme.shapes.small)
    Box(
        modifier = modifier
            .size(size)
            .background(BonyColors.SurfaceAlt, shape)
            .background(BonyColors.AccentBg, shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.Folder,
            contentDescription = "folder",
            tint = BonyColors.Accent,
            modifier = Modifier.size(size * 0.54f),
        )
    }
}

/** A very large glyph for the empty state. */
@Composable
fun EmptyGalleryArt(modifier: Modifier = Modifier) {
    Box(modifier = modifier.size(112.dp), contentAlignment = Alignment.Center) {
        Icon(
            imageVector = Icons.Outlined.FolderShared,
            contentDescription = null,
            tint = BonyColors.RuleStrong,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

package com.synapse.social.studioasinc.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import com.synapse.social.studioasinc.feature.shared.components.IdentityNameRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.res.stringResource
import coil3.compose.AsyncImage
import com.synapse.social.studioasinc.R
import com.synapse.social.studioasinc.feature.shared.theme.Sizes
import com.synapse.social.studioasinc.feature.shared.theme.Spacing

@Composable
fun PostHeader(
    username: String,
    avatarUrl: String?,
    badgeType: String?,
    timestamp: String,
    onUserClick: () -> Unit,
    onMenuClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(Spacing.space12),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = avatarUrl,
            contentDescription = null,
            modifier = Modifier
                .size(Sizes.AvatarMedium)
                .clickable(onClick = onUserClick)
        )

        Spacer(modifier = Modifier.width(Spacing.space12))

        Column(modifier = Modifier.weight(1f)) {
            IdentityNameRow(
                name = username,
                badgeType = badgeType,
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = timestamp,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        IconButton(onClick = onMenuClick) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.cd_more_options)
            )
        }
    }
}

@Preview
@Composable
private fun PostHeaderPreview() {
    MaterialTheme {
        PostHeader(
            username = "john_doe",
            avatarUrl = null,
            badgeType = "verified",
            timestamp = "2 hours ago",
            onUserClick = {},
            onMenuClick = {}
        )
    }
}

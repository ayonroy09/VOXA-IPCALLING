package com.voxa.sip.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.voxa.sip.data.model.Contact
import com.voxa.sip.ui.screens.clickableNoRipple
import com.voxa.sip.ui.screens.clickableWithRipple
import com.voxa.sip.ui.theme.VoxaElevation
import com.voxa.sip.ui.theme.VoxaRadius
import com.voxa.sip.ui.theme.VoxaSignal
import com.voxa.sip.ui.theme.VoxaSpace

@Composable
fun FavoriteContactsRow(
    favorites: List<Contact>,
    onCall: (Contact) -> Unit,
    onRemove: (Contact) -> Unit
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = VoxaSpace.lg),
        horizontalArrangement = Arrangement.spacedBy(VoxaSpace.sm)
    ) {
        items(favorites, key = { it.id }) { contact ->
            FavoriteContactChip(
                contact = contact,
                onCall = { onCall(contact) },
                onRemove = { onRemove(contact) }
            )
        }
    }
}

@Composable
fun FavoriteContactChip(
    contact: Contact,
    onCall: () -> Unit,
    onRemove: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(72.dp)
    ) {
        Box(
            modifier = Modifier.size(58.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(VoxaRadius.field))
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .clickableWithRipple { onCall() },
                contentAlignment = Alignment.Center
            ) {
                if (contact.photoUri != null) {
                    AsyncImage(
                        model = contact.photoUri,
                        contentDescription = "Call ${contact.name}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = contact.name.trim().take(1).uppercase(),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = VoxaElevation.low,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(24.dp)
                    .clickableNoRipple { onRemove() }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Star,
                        contentDescription = "Remove ${contact.name} from favorites",
                        tint = VoxaSignal.amber,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = contact.name,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

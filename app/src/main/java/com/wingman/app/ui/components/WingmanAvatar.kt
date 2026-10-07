package com.wingman.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wingman.app.R
import com.wingman.app.ui.theme.Sunny

/**
 * Wingman's face. [ring] adds the 2dp sunny ring used on the home header and widget. Decorative by default
 * (the name is always next to it); pass [contentDescription] where the face stands alone.
 */
@Composable
fun WingmanAvatar(
    size: Dp,
    modifier: Modifier = Modifier,
    ring: Boolean = false,
    contentDescription: String? = null,
) {
    Image(
        painter = painterResource(R.drawable.wingman_head),
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .then(if (ring) Modifier.border(2.dp, Sunny, CircleShape) else Modifier),
    )
}

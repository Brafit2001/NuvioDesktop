package com.nuvio.app.features.details.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import com.nuvio.app.core.ui.NuvioTokens
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.rating_filmaffinity
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun FilmAffinityRating(
    score: String,
    style: TextStyle,
    color: Color = MaterialTheme.colorScheme.onBackground,
) {
    Row(
        modifier = Modifier.semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4),
    ) {
        Image(
            painter = painterResource(Res.drawable.rating_filmaffinity),
            contentDescription = "FilmAffinity",
            modifier = Modifier.size(NuvioTokens.Space.s20).clip(RoundedCornerShape(NuvioTokens.Radius.xs)),
        )
        Text(text = score, style = style, color = color, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

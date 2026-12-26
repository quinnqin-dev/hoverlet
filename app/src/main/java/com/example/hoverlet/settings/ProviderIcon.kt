package com.example.hoverlet.settings

import androidx.annotation.DrawableRes
import com.example.hoverlet.R
import com.example.hoverlet.ai.provider.ProviderId

@DrawableRes
fun providerIconRes(id: ProviderId): Int = when (id) {
    ProviderId.OPENAI -> R.drawable.ic_provider_openai
    ProviderId.DEEPSEEK -> R.drawable.ic_provider_deepseek
    ProviderId.OPENROUTER -> R.drawable.ic_provider_openrouter
    ProviderId.CUSTOM_OPENAI_COMPATIBLE -> R.drawable.ic_provider_custom
    else -> R.drawable.ic_provider_custom
}

package com.dspro.android.ui.settings

import com.dspro.android.network.SocialPlatform

internal object WebSessionSnapshotCache {
  private val platforms = listOf(SocialPlatform.BILIBILI, SocialPlatform.DOUYIN, SocialPlatform.XHS)

  @Volatile
  private var snapshot: Map<SocialPlatform, Boolean> = platforms.associateWith { false }

  fun current(): Map<SocialPlatform, Boolean> = snapshot

  fun update(next: Map<SocialPlatform, Boolean>) {
    snapshot = platforms.associateWith { platform -> next[platform] == true }
  }

  fun resetForTest() {
    snapshot = platforms.associateWith { false }
  }
}
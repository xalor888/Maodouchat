package com.maodouchat.server.service

data class OrphanGcResult(
    val deletedAttachments: Int,
    val staleAttachmentFiles: Int,
    val stalePostImages: Int,
    val staleGroupAvatars: Int,
    val staleStoryImages: Int = 0,
    val staleStoryVoices: Int = 0,
    val staleStoryVideos: Int = 0,
)

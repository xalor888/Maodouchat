package com.maodouchat.server.repository


/** 群接龙 / 群 PK 委托簇：薄转发至 GroupChainRepository / GroupPkRepository。 */

private val chainRepository = GroupChainRepository()

private val pkRepository = GroupPkRepository()

// 群接龙（委托 GroupChainRepository）

suspend fun GroupCheckinRepository.createChain(chatId: String, creatorId: String, title: String, topic: String, maxEntries: Int): ChainDto? = chainRepository.createChain(chatId, creatorId, title, topic, maxEntries)

suspend fun GroupCheckinRepository.listChains(chatId: String, viewerId: String, limit: Int = 30): List<ChainDto> = chainRepository.listChains(chatId, viewerId, limit)

suspend fun GroupCheckinRepository.getChain(chainId: String, viewerId: String): ChainDto? = chainRepository.getChain(chainId, viewerId)

suspend fun GroupCheckinRepository.joinChain(chainId: String, userId: String, content: String): ChainDto? = chainRepository.joinChain(chainId, userId, content)

// 群 PK（委托 GroupPkRepository）

suspend fun GroupCheckinRepository.createPk(chatId: String, creatorId: String, leftTitle: String, rightTitle: String): PkDto? = pkRepository.createPk(chatId, creatorId, leftTitle, rightTitle)

suspend fun GroupCheckinRepository.listChatPks(chatId: String, viewerId: String, limit: Int = 30): List<PkDto> = pkRepository.listChatPks(chatId, viewerId, limit)

suspend fun GroupCheckinRepository.getPk(pkId: String, viewerId: String): PkDto? = pkRepository.getPk(pkId, viewerId)

suspend fun GroupCheckinRepository.votePk(pkId: String, userId: String, choice: String): PkDto? = pkRepository.votePk(pkId, userId, choice)

suspend fun GroupCheckinRepository.closePk(pkId: String, userId: String): PkDto? = pkRepository.closePk(pkId, userId)

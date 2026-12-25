package com.infinitezerone.minibgm.feature.subject.di

import com.infinitezerone.minibgm.feature.subject.EpisodeDetailViewModel
import com.infinitezerone.minibgm.feature.subject.SubjectDetailViewModel
import com.infinitezerone.minibgm.feature.subject.TopicDetailViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val subjectModule =
    module {
        // Koin parametersOf 模式：subjectId 由调用方经 parametersOf 传入（Koin 4 Definition 解构写法）
        viewModel { (subjectId: Long) ->
            SubjectDetailViewModel(
                subjectRepository = get(),
                subjectId = subjectId,
                collectionRepository = get(),
                communityRepository = get(),
                authRepository = get(),
                settingsRepository = get(),
                searchRepository = getOrNull(),
            )
        }

        viewModel { (subjectId: Long, episodeId: Long) ->
            EpisodeDetailViewModel(
                subjectId = subjectId,
                episodeId = episodeId,
                subjectRepository = get(),
                collectionRepository = get(),
                communityRepository = get(),
                authRepository = get(),
                settingsRepository = get(),
            )
        }

        viewModel { params ->
            val topicId = runCatching { params.get<Long>(0) }.getOrDefault(0L)
            val type = runCatching { params.get<String>(1) }.getOrDefault("subject")
            TopicDetailViewModel(
                topicId = topicId,
                type = type,
                communityRepository = get(),
                authRepository = get(),
                // 必填：漏传会静默退化成"回帖排序不落库"（默认值兜住、Koin 与单测都不报错）
                settingsRepository = get(),
            )
        }
    }

package com.infinitezerone.minibgm.core.ai.di

import com.infinitezerone.minibgm.core.ai.BgmAiAgentService
import com.infinitezerone.minibgm.core.ai.DefaultBgmAiAgentService
import com.infinitezerone.minibgm.core.ai.DefaultPendingActionExecutor
import com.infinitezerone.minibgm.core.ai.PendingActionExecutor
import com.infinitezerone.minibgm.core.ai.PendingActionStore
import com.infinitezerone.minibgm.core.ai.tools.CollectionTools
import com.infinitezerone.minibgm.core.ai.tools.ScheduleTools
import com.infinitezerone.minibgm.core.ai.tools.SubjectTools
import org.koin.dsl.module

fun aiModule(userAgent: String? = null) =
    module {
        single { PendingActionStore() }
        single { ScheduleTools(scheduleRepository = get()) }
        single { SubjectTools(searchRepository = get(), subjectRepository = get()) }
        single { CollectionTools(collectionRepository = get(), pendingActionStore = get<PendingActionStore>()) }
        single<PendingActionExecutor> {
            DefaultPendingActionExecutor(
                collectionRepository = get(),
            )
        }

        single {
            val engine = getOrNull<io.ktor.client.engine.HttpClientEngine>()
            val ua = userAgent ?: com.infinitezerone.minibgm.core.ai.wire.OpenAiWireClient.DEFAULT_USER_AGENT
            if (engine != null) {
                com.infinitezerone.minibgm.core.ai.wire.OpenAiWireClient(
                    engine = engine,
                    userAgent = ua,
                )
            } else {
                com.infinitezerone.minibgm.core.ai.wire.OpenAiWireClient(
                    userAgent = ua,
                )
            }
        }

        single<BgmAiAgentService> {
            DefaultBgmAiAgentService(
                settingsRepository = get(),
                scheduleTools = getOrNull(),
                subjectTools = getOrNull(),
                collectionTools = getOrNull(),
                pendingActionExecutor = getOrNull(),
                pendingActionStore = getOrNull(),
                wireClient = getOrNull(),
            )
        }
    }

val aiModule = aiModule()

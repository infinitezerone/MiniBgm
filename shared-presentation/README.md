# `:shared-presentation`

## 模块职责
跨端共享的表现层状态机模块（KMP：`android` + `iosArm64` + `iosSimulatorArm64`）。收敛无视频核心业务页面的 ViewModel / 状态投影 / 语义事件，供 Android Compose 与 iOS SwiftUI 共用同一套业务真值：
- `SharedScheduleViewModel`（放送时刻表）
- `SharedSearchViewModel` + `SharedPagingSupport`（搜索、游标分页、排序、历史、离线降级）
- `SharedUserCollectionsViewModel`（用户收藏分区缓存与乐观更新）
- `SharedSubjectDetailViewModel`（条目详情、分集分页、概览/社区懒加载、打卡与撤销）

## 约束
- 严禁依赖 Android SDK、Jetpack Compose、`java.time.*`、`@StringRes` / `R.string` 或视频/种子/播放器模块。
- 一次性提示一律下发纯语义事件（sealed interface），本地化文案由 Android / iOS UI 层各自解析。

## Module dependency graph

<!--region graph-->
```mermaid
---
config:
  layout: elk
  elk:
    nodePlacementStrategy: SIMPLE
---
graph TB
  subgraph :core
    direction TB
    :core:common[common]:::kmp-library
    :core:data[data]:::kmp-library
    :core:database[database]:::kmp-library
    :core:datastore[datastore]:::kmp-library
    :core:model[model]:::kmp-library
    :core:network[network]:::kmp-library
  end
  :shared-presentation[shared-presentation]:::kmp-library

  :core:data -.->|commonMainImplementation| :core:common
  :core:data -.->|commonMainImplementation| :core:database
  :core:data -.->|commonMainImplementation| :core:datastore
  :core:data -.->|commonMainImplementation| :core:model
  :core:data -.->|commonMainImplementation| :core:network
  :core:database -.->|commonMainImplementation| :core:common
  :core:database -.->|commonMainImplementation| :core:model
  :core:datastore -.->|commonMainImplementation| :core:common
  :core:datastore -.->|commonMainImplementation| :core:model
  :core:network -.->|commonMainImplementation| :core:common
  :core:network -.->|commonMainImplementation| :core:model
  :shared-presentation -.->|commonMainImplementation| :core:common
  :shared-presentation -.->|commonMainApi| :core:data
  :shared-presentation -.->|commonMainApi| :core:model

classDef android-application fill:#CAFFBF,stroke:#000,stroke-width:2px,color:#000;
classDef android-feature fill:#FFD6A5,stroke:#000,stroke-width:2px,color:#000;
classDef kmp-library fill:#9BF6FF,stroke:#000,stroke-width:2px,color:#000;
classDef android-library fill:#BDB2FF,stroke:#000,stroke-width:2px,color:#000;
classDef unknown fill:#FFADAD,stroke:#000,stroke-width:2px,color:#000;
```

<details><summary>📋 Graph legend</summary>

```mermaid
graph TB
  application[application]:::android-application
  feature[feature]:::android-feature
  kmp library[kmp library]:::kmp-library
  android library[android library]:::android-library

  application -.-> feature
  library --> kmp library

classDef android-application fill:#CAFFBF,stroke:#000,stroke-width:2px,color:#000;
classDef android-feature fill:#FFD6A5,stroke:#000,stroke-width:2px,color:#000;
classDef kmp-library fill:#9BF6FF,stroke:#000,stroke-width:2px,color:#000;
classDef android-library fill:#BDB2FF,stroke:#000,stroke-width:2px,color:#000;
classDef unknown fill:#FFADAD,stroke:#000,stroke-width:2px,color:#000;
```

</details>
<!--endregion-->

# `:shared-ios`

## 模块职责
iOS 无视频版 KMP Umbrella 导出模块（`iosArm64` + `iosSimulatorArm64`）。通过 **Kotlin 2.5.0 Swift Export**（`swiftPackageIntegration`）生成本地 Swift Package（`shared-ios/SwiftPackage/Debug`），内置 `KotlinCoroutineSupport` 直接将 `suspend` / `Flow` 桥接为 Swift `async throws` / `AsyncSequence`。

- `MiniBgmIosBridge`：Koin 装配 + 纯 Repository 门面（认证、同步、搜索、详情、本地收藏与 Outbox 上传）
- `IosScheduleViewModel` / `IosSearchViewModel` / `IosSubjectDetailViewModel`：将 `:shared-presentation` 共享状态拍平为 Swift 友好 DTO 的薄适配层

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
    :core:ai[ai]:::kmp-library
    :core:common[common]:::kmp-library
    :core:data[data]:::kmp-library
    :core:database[database]:::kmp-library
    :core:datastore[datastore]:::kmp-library
    :core:model[model]:::kmp-library
    :core:network[network]:::kmp-library
  end
  :shared-presentation[shared-presentation]:::kmp-library
  :shared-ios[shared-ios]:::unknown

  :core:ai -.->|commonMainImplementation| :core:common
  :core:ai -.->|commonMainImplementation| :core:data
  :core:ai -.->|commonMainImplementation| :core:model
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
  :shared-ios -.->|commonMainImplementation| :core:ai
  :shared-ios -.->|commonMainImplementation| :core:common
  :shared-ios -.->|commonMainImplementation| :core:data
  :shared-ios -.->|commonMainImplementation| :core:database
  :shared-ios -.->|commonMainImplementation| :core:datastore
  :shared-ios -.->|commonMainImplementation| :core:model
  :shared-ios -.->|commonMainImplementation| :core:network
  :shared-ios -.->|commonMainImplementation| :shared-presentation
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

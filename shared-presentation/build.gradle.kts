import com.infinitezerone.minibgm.enableIosTargets
import com.infinitezerone.minibgm.kmpAndroidLibrary

plugins {
    alias(libs.plugins.minibgm.kmp.library)
}

kmpAndroidLibrary {
    namespace = "com.infinitezerone.minibgm.shared.presentation"
}

enableIosTargets()

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":core:model"))
            implementation(project(":core:common"))
            api(project(":core:data"))

            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.datetime)
        }
    }
}

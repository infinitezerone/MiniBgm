import com.infinitezerone.minibgm.enableIosTargets
import com.infinitezerone.minibgm.kmpAndroidLibrary

plugins {
    alias(libs.plugins.minibgm.kmp.library)
}

kmpAndroidLibrary {
    namespace = "com.infinitezerone.minibgm.core.common"
}

enableIosTargets()

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(libs.touchlab.kermit)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.datetime)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

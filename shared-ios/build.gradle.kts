import org.jetbrains.kotlin.gradle.swiftexport.ExperimentalSwiftExportDsl

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(project(":core:model"))
            implementation(project(":core:common"))
            implementation(project(":core:database"))
            implementation(project(":core:datastore"))
            implementation(project(":core:network"))
            implementation(project(":core:data"))
            implementation(project(":core:ai"))
            implementation(project(":shared-presentation"))

            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.koin.core)
        }
    }

    @OptIn(ExperimentalSwiftExportDsl::class)
    export {
        swift {
            moduleName = "MiniBgmShared"
            rootPackage = "com.infinitezerone.minibgm.shared"

            swiftPackageIntegration {
                outputDirectory = layout.projectDirectory.dir("SwiftPackage")
            }
        }
    }
}

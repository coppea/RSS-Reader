import com.android.build.api.variant.DeviceTestBuilder
import com.android.build.api.variant.HasDeviceTestsBuilder
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val versionCodeEnv = providers.environmentVariable("RSS_VERSION_CODE").orNull?.toIntOrNull() ?: 1
val versionNameEnv = providers.environmentVariable("RSS_VERSION_NAME").orNull?.takeIf { it.isNotBlank() } ?: "1.00"

val enableReleaseMinify = providers.gradleProperty("releaseMinify").orElse("true").get().toBoolean()

val keystorePasswordEnv = providers.environmentVariable("KEYSTORE_PASSWORD").orNull
val keyAliasEnv = providers.environmentVariable("KEY_ALIAS").orNull
val keyPasswordEnv = providers.environmentVariable("KEY_PASSWORD").orNull

val releaseKeystoreFile = file("keystore.jks")
val hasReleaseSigning = releaseKeystoreFile.exists() &&
    !keystorePasswordEnv.isNullOrBlank() &&
    !keyAliasEnv.isNullOrBlank() &&
    !keyPasswordEnv.isNullOrBlank()

android {
    namespace = "cn.coppea.rssreader"
    // miuix 0.9.5-rc08 的 AAR 元数据要求 compileSdk >= 37.2（仅编译期，targetSdk 仍为 35）
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    testBuildType = "release"

    defaultConfig {
        applicationId = "cn.coppea.rssreader"
        minSdk = 26
        targetSdk = 35
        versionCode = versionCodeEnv
        versionName = versionNameEnv

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = keystorePasswordEnv
                keyAlias = keyAliasEnv
                keyPassword = keyPasswordEnv
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = enableReleaseMinify
            isShrinkResources = enableReleaseMinify
            vcsInfo.include = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    // mochi-compose maps low-latency sound effects directly from uncompressed APK bytes
    androidResources {
        noCompress += listOf("wav")
        localeFilters += listOf("zh", "zh-rCN", "en")
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
            )
        }
    }

    // miuix 0.9.5-rc08 的产物是 Java 21 字节码；miuix-nav 的内联函数要求模块本身也用 JVM 21 编译
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = false
    }

    lint {
        checkReleaseBuilds = false
        ignoreTestSources = true
        htmlReport = true
        xmlReport = false
        sarifReport = false
        textReport = false
        abortOnError = true
        error += setOf(
            "MochiDefaultClickable",
            "MochiDotJoinedText",
            "MochiNestedCard",
            "MochiMultipleHeroButtons",
            "MochiGradientBackground",
            "MochiEmojiText",
            "MochiCircularCorner",
            "MochiListRowPress",
            "MochiUnauthorizedBorder",
            "MochiUnauthorizedShadow",
            "MochiHardcodedShadow",
            "MochiInstantIcon",
            "MochiInstantCounter",
            "MochiDoubleSizeAnimation",
        )
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

val isCi = providers.environmentVariable("CI").orNull.equals("true", ignoreCase = true)

androidComponents {
    beforeVariants { variantBuilder ->
        (variantBuilder as? HasDeviceTestsBuilder)
            ?.deviceTests
            ?.get(DeviceTestBuilder.ANDROID_TEST_TYPE)
            ?.enable = false
    }
    beforeVariants(selector().withBuildType("debug")) { variantBuilder ->
        if (isCi) {
            variantBuilder.enable = false
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

dependencies {
    implementation(libs.mochi.compose)
    implementation(libs.mochi.icons)
    implementation(libs.mochi.ios)
    implementation(libs.mochi.nav.typed)

    // miuix（重构期与 mochi 并存，B0 spike 起）
    implementation(libs.miuix.ui)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.icons.symbol)
    implementation(libs.miuix.glass)
    implementation(libs.miuix.nav)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.browser)

    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.androidx.work.runtime.ktx)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.example.homeworkreminder"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.homeworkreminder"
        manifestPlaceholders["appLabel"] = "cy学习通"
        minSdk = 26
        targetSdk = 35
        versionCode = 25
        versionName = "0.1.24"
        buildConfigField("boolean", "DEMO_MODE", "false")
    }

    buildTypes {
        // 演示构建：独立包名 + 独立（debug）签名，可与正式版同时安装在手机上，互不覆盖。
        debug {
            applicationIdSuffix = ".demo"
            versionNameSuffix = "-demo"
            manifestPlaceholders["appLabel"] = "cy学习通 演示"
            buildConfigField("boolean", "DEMO_MODE", "true")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }
}

// 内置课表是可选的：根目录有 schedule.json 就复制进 assets，没有就确保不带。
// 个人课表不入仓库，所以默认构建出来的应用是空课表，由用户自己导入。
val syncScheduleJson by tasks.registering {
    val source = rootProject.projectDir.parentFile.resolve("schedule.json")
    val target = layout.projectDirectory.file("src/main/assets/schedule.json").asFile
    doLast {
        if (source.isFile) {
            target.parentFile.mkdirs()
            source.copyTo(target, overwrite = true)
        } else {
            // 上一次构建留下的副本也不能带走，否则新包会带着别人的课表。
            target.delete()
        }
    }
}

tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(syncScheduleJson) }

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.jsoup)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.serialization.json)
}

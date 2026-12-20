plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.compcw.workbook"
    compileSdk = 34

    // 서명 키를 고정해야 새 APK를 기존 앱 위에 업데이트로 설치할 수 있다.
    // 키는 저장소에 두지 않고 CI의 Secrets 에서 환경변수로 받는다(없으면 임시 debug 키).
    val ksPath = System.getenv("WORKBOOK_KEYSTORE")
    signingConfigs {
        if (ksPath != null) {
            create("fixed") {
                storeFile = file(ksPath)
                storePassword = System.getenv("WORKBOOK_KEYSTORE_PASSWORD")
                keyAlias = "workbook"
                keyPassword = System.getenv("WORKBOOK_KEYSTORE_PASSWORD")
            }
        }
    }

    defaultConfig {
        applicationId = "com.compcw.workbook"
        minSdk = 26
        targetSdk = 34
        // CI가 -Pvcode=<빌드 번호>를 넘기고, 이 번호가 Release 태그(workbook-app-<번호>)와 같다.
        val vcode = (project.findProperty("vcode") as String?)?.toInt() ?: 1
        versionCode = vcode
        versionName = "1.0.$vcode"
        buildConfigField("String", "UPDATE_REPO", "\"compcwGit/family-apps\"")
    }

    buildTypes {
        debug { if (ksPath != null) signingConfig = signingConfigs.getByName("fixed") }
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.core:core-ktx:1.13.1")
}

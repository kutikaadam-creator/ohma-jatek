plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "hu.ohma.varazserdo"
    compileSdk = 35

    defaultConfig {
        applicationId = "hu.ohma.varazserdo"
        minSdk = 24
        targetSdk = 35
        versionCode = 2
        versionName = "1.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    // az mp3-ak egyben, tömörítetlenül kerülnek az APK-ba (gyors, pontos tekerés)
    androidResources {
        noCompress += listOf("mp3")
    }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/webassets"))
}

// A játék (index.html), az illusztrációk és a hangoskönyv (hang/mix) a tároló gyökeréből
// kerül az app assets mappájába, így a weboldal és az app ugyanazt a forrást használja.
val copyWeb = tasks.register<Sync>("copyWeb") {
    into(layout.buildDirectory.dir("generated/webassets"))
    from("../../index.html")
    from("../../kepek") { into("kepek") }
    from("../../hang") { into("hang") }
}
tasks.matching { it.name.matches(Regex("merge.*Assets")) }.configureEach { dependsOn(copyWeb) }

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
}

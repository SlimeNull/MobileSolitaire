import java.util.Properties

plugins {
    id("com.android.application")
}

val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore/keystore.properties")
    if (file.isFile) file.inputStream().use(::load)
}

android {
    namespace = "com.slimenull.solitaire"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.slimenull.solitaire"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
            storePassword = keystoreProperties.getProperty("storePassword")
            keyAlias = keystoreProperties.getProperty("keyAlias")
            keyPassword = keystoreProperties.getProperty("keyPassword")
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("release")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

tasks.withType<Test>().configureEach {
    maxHeapSize = "4g"
    testLogging { showStandardStreams = true }
    // Deal generation runs only when asked for: ./gradlew :app:testDebugUnitTest --tests '*DealGenerator*' -PgenDeals=1
    systemProperty("genDeals", project.findProperty("genDeals")?.toString() ?: "")
    systemProperty("measureModes", project.findProperty("measureModes")?.toString() ?: "")
    systemProperty("dealsDir", rootProject.file("app/src/main/assets/deals").absolutePath)
}

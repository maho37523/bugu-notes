plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.dspro.android"
    compileSdk = 35
    buildToolsVersion = "35.0.1"

    defaultConfig {
        applicationId = "com.dspro.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 40
        versionName = "1.0.0"
        ndk { abiFilters += "arm64-v8a" }
        testInstrumentationRunner = "com.dspro.android.testing.ChatGptInstrumentation"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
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
        compose = true
    }
    lint {
        disable += "ProduceStateDoesNotAssignValue"
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

ksp {
    arg("room.schemaLocation", file("schemas").absolutePath)
}

val gradleLibs = requireNotNull(gradle.gradleHomeDir).resolve("lib")
val testGson = files(gradleLibs.resolve("gson-2.10.jar"))
// Reuse the existing JVM adapter for Android's org.json APIs.
val compileTestJson by tasks.registering(JavaCompile::class) {
    source(fileTree("../../tools/regression/lifecycle019") { include("JSONObject.java", "JSONArray.java") })
    classpath = testGson
    destinationDirectory.set(layout.buildDirectory.dir("classes/test-json"))
    options.release.set(17)
}
val testJsonClasspath = files(compileTestJson.flatMap { it.destinationDirectory }, testGson)

androidComponents {
    onVariants { variant ->
        variant.hostTests.values.forEach { hostTest ->
            hostTest.configureTestTask { test ->
                test.classpath = testJsonClasspath + test.classpath
            }
        }
    }
}

dependencies {
    implementation(files("libs/sherpa-onnx.aar"))
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    debugImplementation("androidx.compose.ui:ui-tooling")
    // Gradle 8.9 already ships the JUnit 4 runner used by these offline tests.
    testImplementation(files(gradleLibs.resolve("junit-4.13.2.jar"), gradleLibs.resolve("hamcrest-core-1.3.jar")))
    testRuntimeOnly("org.xerial:sqlite-jdbc:3.41.2.2")
}

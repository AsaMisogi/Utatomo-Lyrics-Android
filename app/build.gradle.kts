plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "fun.asogi.utatomo"
    compileSdk = 36
    buildToolsVersion = "36.1.0"
    defaultConfig {
        applicationId = "fun.asogi.utatomo"
        minSdk = 26
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Android 独立版本序列；1.0.0 的全功能对标基线是桌面版 0.13.0。
        versionCode = providers.gradleProperty("utatomoCode").orNull?.toInt() ?: 10002
        versionName = providers.gradleProperty("utatomoName").orNull ?: "1.0.2"
    }
    if (providers.gradleProperty("utatomoDevKey").orNull=="true") {
        // 仅覆盖开发验收包的公钥；绝不将 .keys 配成资源目录。
        sourceSets["release"].assets.srcDir(rootProject.file("build/dev-public"))
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        create("deltaTestTarget") {
            initWith(getByName("debug"))
            matchingFallbacks += "debug"
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    sourceSets["androidTest"].assets.srcDir(layout.buildDirectory.dir("delta/assets").get().asFile)
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    // 两个二进制词库要用 AssetFileDescriptor 映射，不能被 AAPT 压缩。
    androidResources { noCompress += listOf("cmudict.bin", "jyutping.bin") }
    packaging.resources.merges += setOf("META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/CONTRIBUTORS.md")
}

dependencies {
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation(platform("androidx.compose:compose-bom:2026.03.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("com.caverock:androidsvg-aar:1.4")
    implementation("androidx.media3:media3-exoplayer:1.9.0")
    implementation("androidx.media3:media3-session:1.9.0")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.datastore:datastore-preferences:1.2.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.atilika.kuromoji:kuromoji-ipadic:0.9.0")
    implementation("com.google.code.gson:gson:2.13.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.xerial:sqlite-jdbc:3.49.1.0")
}

// 两个真实 debug 签名 APK；只把差分与目标元数据放进测试包，不进入运行时。
androidComponents.onVariants(androidComponents.selector().withBuildType("deltaTestTarget")) { variant ->
    variant.outputs.forEach {
        it.versionCode.set(10003)
        it.versionName.set("1.0.3")
    }
}
val fixture = tasks.register<Exec>("prepareDeltaFixture") {
    dependsOn("assembleDebug","assembleDeltaTestTarget")
    val old = layout.buildDirectory.file("outputs/apk/debug/app-debug.apk")
    val new = layout.buildDirectory.file("outputs/apk/deltaTestTarget/app-deltaTestTarget.apk")
    val dest = layout.buildDirectory.dir("delta/assets")
    val script = rootProject.file("scripts/make_android_patch.py")
    inputs.files(old,new,script)
    outputs.dir(dest)
    doFirst {
        dest.get().asFile.mkdirs()
        commandLine("python","-X","utf8",script,old.get().asFile,new.get().asFile,
            dest.get().file("device.patch").asFile,"--fixture")
    }
}
tasks.matching { it.name=="mergeDebugAndroidTestAssets" || it.name=="testDebugUnitTest" }.configureEach {
    dependsOn(fixture)
    inputs.dir(layout.buildDirectory.dir("delta/assets"))
}

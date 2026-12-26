@file:Suppress("UnstableApiUsage")

plugins {
    id("com.android.application")
    id("kotlin-android")
    id("com.google.devtools.ksp")
    id("kotlin-parcelize")
}

setupApp()

android {
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
    }
    ksp {
        arg("room.incremental", "true")
        arg("room.schemaLocation", "$projectDir/schemas")
    }
    bundle {
        language {
            enableSplit = false
        }
    }
    buildFeatures {
        buildConfig = true
        viewBinding = true
        aidl = true
    }
    namespace = "io.nekohasekai.sagernet"
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
    androidResources {
        generateLocaleConfig = true
    }
}

dependencies {

    implementation(fileTree("libs"))

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("androidx.core:core-ktx:1.13.0")
    implementation("androidx.recyclerview:recyclerview:1.3.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.fragment:fragment-ktx:1.5.6")
    implementation("androidx.browser:browser:1.5.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.navigation:navigation-fragment-ktx:2.6.0")
    implementation("androidx.navigation:navigation-ui-ktx:2.6.0")
    implementation("androidx.preference:preference-ktx:1.2.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.work:work-runtime-ktx:2.8.1")
    implementation("androidx.work:work-multiprocess:2.8.1")

    implementation("com.google.android.material:material:1.12.0")
    implementation("com.google.code.gson:gson:2.14.0")

    implementation("com.github.jenly1314:zxing-lite:2.1.1")
    implementation("com.blacksquircle.ui:editorkit:2.9.0")
    implementation("com.blacksquircle.ui:language-base:2.9.0")
    implementation("com.blacksquircle.ui:language-json:2.9.0")

    implementation("com.squareup.okhttp3:okhttp:5.4.0")
    implementation("org.yaml:snakeyaml:2.4")
    implementation("com.github.daniel-stoneuk:material-about-library:3.2.0-rc01")
    implementation("com.jakewharton:process-phoenix:2.1.2")
    implementation("com.esotericsoftware:kryo:5.6.2")
    implementation("com.google.guava:guava:33.4.8-android")
    implementation("org.ini4j:ini4j:0.5.4")

    implementation("com.simplecityapps:recyclerview-fastscroll:2.0.1") {
        exclude(group = "androidx.recyclerview")
        exclude(group = "androidx.appcompat")
    }

    implementation("androidx.room:room-runtime:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    implementation("com.github.MatrixDev.Roomigrant:RoomigrantLib:0.3.4")
    ksp("com.github.MatrixDev.Roomigrant:RoomigrantCompiler:0.3.4")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.3")

    testImplementation("junit:junit:4.13.2")
    // Real org.json implementation for JVM unit tests (the Android stub throws).
    testImplementation("org.json:json:20240303")
}

// CI diagnostic (temporary): surface unit-test failure details in lint.txt,
// which the CI failure-comment step greps.
val diagReport by tasks.registering {
    doLast {
        val out = layout.buildDirectory.file("lint.txt").get().asFile
        val sb = StringBuilder()
        val resultsDir = layout.buildDirectory.dir("test-results").get().asFile
        resultsDir.walkTopDown().filter { it.name.endsWith(".xml") }.forEach { f ->
            val text = f.readText()
            if (text.contains("failures=\"0\"") && text.contains("errors=\"0\"")) return@forEach
            sb.append("FAILED suite ").append(f.name).append('\n')
            Regex("""<testcase name="([^"]+)"[^>]*(?<!/)>(.*?)</testcase>""", RegexOption.DOT_MATCHES_ALL)
                .findAll(text).forEach { m ->
                    if (m.groupValues[2].contains("<failure") || m.groupValues[2].contains("<error")) {
                        val msg = Regex("""message="([^"]*)"""").find(m.groupValues[2])
                            ?.groupValues?.get(1)?.take(300)
                        sb.append("FAILED test ").append(m.groupValues[1])
                            .append(" : ").append(msg).append('\n')
                    }
                }
        }
        if (sb.isNotEmpty()) out.appendText(sb.toString())
    }
}
tasks.withType<Test>().configureEach { finalizedBy(diagReport) }

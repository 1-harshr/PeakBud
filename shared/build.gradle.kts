import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

/**
 * Generates Kotlin accessors (Str.*, Plurals.*) from shared/strings/strings.xml, the one source of in-app text for Android
 * and iOS. Android string escapes are applied so the text matches what Android resources produced.
 */
abstract class GenerateStrings : DefaultTask() {
    @get:InputFile abstract val source: RegularFileProperty
    /** iOS wording for strings that mention Android; same names as in [source]. */
    @get:InputFile abstract val iosSource: RegularFileProperty
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun generate() {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(source.get().asFile)
        val iosDocument = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(iosSource.get().asFile)
        fun unescape(raw: String): String {
            var text = raw.trim()
            if (text.length >= 2 && text.startsWith('"') && text.endsWith('"')) text = text.substring(1, text.length - 1)
            else text = text.replace(Regex("\\s+"), " ")
            val out = StringBuilder()
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (c == '\\' && i + 1 < text.length) {
                    when (val next = text[i + 1]) {
                        'n' -> out.append('\n'); 't' -> out.append('\t')
                        'u' -> { out.append(text.substring(i + 2, i + 6).toInt(16).toChar()); i += 4 }
                        else -> out.append(next)
                    }
                    i += 2
                } else { out.append(c); i++ }
            }
            return out.toString()
        }
        fun literal(value: String) = "\"" + value.flatMap { c ->
            when (c) { '\\' -> listOf('\\', '\\'); '"' -> listOf('\\', '"'); '$' -> listOf('\\', '$'); '\n' -> listOf('\\', 'n'); '\t' -> listOf('\\', 't'); else -> listOf(c) }
        }.joinToString("") + "\""
        val strings = document.getElementsByTagName("string")
        val iosStrings = iosDocument.getElementsByTagName("string").let { list ->
            (0 until list.length).map { list.item(it) as Element }.associate { it.getAttribute("name") to unescape(it.textContent) }
        }
        val names = (0 until strings.length).map { (strings.item(it) as Element).getAttribute("name") }.toSet()
        require(names.containsAll(iosStrings.keys)) { "strings-ios.xml names not in strings.xml: ${iosStrings.keys - names}" }
        val plurals = document.getElementsByTagName("plurals")
        val code = buildString {
            appendLine("// Generated from shared/strings/strings.xml by :shared:generateStrings. Do not edit.")
            appendLine("package com.harsh.peakbud.ui.text")
            appendLine()
            appendLine("import com.harsh.peakbud.platform.isIos")
            appendLine()
            appendLine("@Suppress(\"ObjectPropertyName\", \"unused\")")
            appendLine("object Str {")
            for (i in 0 until strings.length) {
                val element = strings.item(i) as Element
                val name = element.getAttribute("name")
                val text = literal(unescape(element.textContent))
                val value = iosStrings[name]?.let { "if (isIos) ${literal(it)} else $text" } ?: text
                appendLine("    val $name = StringRes(${literal(name)}, $value)")
            }
            appendLine("}")
            appendLine()
            appendLine("@Suppress(\"ObjectPropertyName\", \"unused\")")
            appendLine("object Plurals {")
            for (i in 0 until plurals.length) {
                val element = plurals.item(i) as Element
                val items = element.getElementsByTagName("item")
                val forms = (0 until items.length).map { items.item(it) as Element }.associate { it.getAttribute("quantity") to unescape(it.textContent) }
                val other = forms.getValue("other")
                appendLine("    val ${element.getAttribute("name")} = PluralsRes(${literal(element.getAttribute("name"))}, one = ${literal(forms["one"] ?: other)}, other = ${literal(other)})")
            }
            appendLine("}")
        }
        val target = output.get().asFile.resolve("com/harsh/peakbud/ui/text/Strings.kt")
        target.parentFile.mkdirs()
        target.writeText(code)
    }
}

val generateStrings = tasks.register<GenerateStrings>("generateStrings") {
    source.set(layout.projectDirectory.file("strings/strings.xml"))
    iosSource.set(layout.projectDirectory.file("strings/strings-ios.xml"))
    output.set(layout.buildDirectory.dir("generated/strings/commonMain/kotlin"))
}

kotlin {
    android {
        namespace = "com.harsh.peakbud.shared"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = 26
        androidResources { enable = true }
        withHostTest { isIncludeAndroidResources = true }
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) }
    }

    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
    }

    compilerOptions {
        freeCompilerArgs.addAll("-Xexpect-actual-classes")
        optIn.addAll("kotlin.time.ExperimentalTime", "kotlinx.cinterop.ExperimentalForeignApi")
    }

    sourceSets {
        commonMain {
            kotlin.srcDir(generateStrings)
            dependencies {
                implementation(libs.compose.mp.runtime)
                implementation(libs.compose.mp.foundation)
                implementation(libs.compose.mp.ui)
                implementation(libs.compose.mp.material3)
                implementation(libs.compose.mp.resources)
                implementation(libs.compose.mp.ui.tooling.preview)
                implementation(libs.lifecycle.mp.viewmodel.compose)
                implementation(libs.lifecycle.mp.runtime.compose)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.okio)
                implementation(libs.androidx.room.runtime)
                implementation(libs.androidx.sqlite.bundled)
                implementation(libs.androidx.datastore.preferences.core)
            }
        }
        androidMain.dependencies {
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.androidx.core.ktx)
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.lifecycle.runtime.ktx)
            implementation(libs.androidx.datastore.preferences)
            implementation(libs.androidx.exifinterface)
            implementation(libs.androidx.camera.core)
            implementation(libs.androidx.camera.camera2)
            implementation(libs.androidx.camera.lifecycle)
            implementation(libs.androidx.camera.view)
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.junit)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.json.test)
        }
    }
}

compose.resources {
    publicResClass = true
    packageOfResClass = "com.harsh.peakbud.resources"
}

room { schemaDirectory("$projectDir/schemas") }

dependencies {
    listOf("kspAndroid", "kspIosArm64", "kspIosSimulatorArm64").forEach { add(it, libs.androidx.room.compiler) }
}

// The online tests build whole map tiles in memory; Gradle's default 512 MB sometimes runs out.
tasks.withType<Test>().configureEach { maxHeapSize = "2g" }

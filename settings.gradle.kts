pluginManagement {
    includeBuild("gradle/build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        maven(url = "https://www.jitpack.io")
    }
}

dependencyResolutionManagement {
    versionCatalogs {
        create("libs") {
            library("kotlinx-coroutines-playServices", "org.jetbrains.kotlinx", "kotlinx-coroutines-play-services")
                .versionRef("kotlinx-coroutines")
            version("mlkit-ocr", "16.0.1")
            library("mlkit-latin", "com.google.mlkit", "text-recognition").versionRef("mlkit-ocr")
            library("mlkit-japanese", "com.google.mlkit", "text-recognition-japanese").versionRef("mlkit-ocr")
            library("mlkit-korean", "com.google.mlkit", "text-recognition-korean").versionRef("mlkit-ocr")
            library("mlkit-chinese", "com.google.mlkit", "text-recognition-chinese").versionRef("mlkit-ocr")
            library("tesseract", "cz.adaptech.tesseract4android:tesseract4android:4.9.0")
            library("instrumentationRunner", "androidx.test:runner:1.7.0")
            library("mlkit-translate", "com.google.mlkit:translate:17.0.3")
            library("mlkit-languageId", "com.google.mlkit:language-id:17.0.6")
            library("liteRtLm", "com.google.ai.edge.litertlm:litertlm-android:0.21.0")
            library("sherpaOnnx", "com.k2fsa:sherpa-onnx-static-link-onnxruntime:1.12.39")
        }
        create("mihonx") {
            from(files("gradle/mihon.versions.toml"))
        }
    }

    @Suppress("UnstableApiUsage")
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)

    @Suppress("UnstableApiUsage")
    repositories {
        google()
        mavenCentral()
        maven(url = "https://www.jitpack.io")
        exclusiveContent {
            forRepository {
                ivy {
                    url = uri("https://github.com/k2-fsa/sherpa-onnx/releases/download")
                    patternLayout { artifact("v[revision]/[module]-[revision].[ext]") }
                    metadataSources { artifact() }
                }
            }
            filter { includeModule("com.k2fsa", "sherpa-onnx-static-link-onnxruntime") }
        }
    }
}

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

rootProject.name = "Mihon"
include(":app")
include(":baseline-profile")
include(":core-metadata")
include(":core:archive")
include(":core:common")
include(":core:metro")
include(":core:navigation")
include(":data")
include(":domain")
include(":i18n")
include(":icons:custom-material-symbols")
include(":icons:material-symbols")
include(":icons:simple-icons")
include(":presentation-core")
include(":presentation-widget")
include(":source-api")
include(":source-local")
include(":telemetry")

plugins {
    id("com.android.library")
}

// Native on-device language model (llama.cpp) for the dictation AI.
// Separate module so its ggml copy never clashes with whisper.cpp's.
android {
    namespace = "nl.endless.llm"
    compileSdk = 35
    defaultConfig {
        minSdk = 26
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        externalNativeBuild { cmake { arguments += listOf("-DCMAKE_BUILD_TYPE=Release") } }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}

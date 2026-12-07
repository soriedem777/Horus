plugins {
    id("com.android.library")
    alias(libs.plugins.kotlin.android)
}

// Motor de geração de imagem do Hórus (stable-diffusion.cpp).
// Módulo separado porque o stable-diffusion.cpp traz o próprio ggml, que não
// pode ser compilado no mesmo projeto CMake do llama.cpp do :app.
android {
    namespace = "com.druk.imagem"
    compileSdk = libs.versions.compileSdk.get().toInt()
    ndkVersion = "27.2.12479018"

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()

        externalNativeBuild {
            cmake {
                arguments += "-DCMAKE_BUILD_TYPE=Release"
                arguments += "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"
                arguments += "-DANDROID_STL=c++_static"
            }
        }

        ndk {
            // Gerar imagem no x86_64 (emuladores) não compensa: só ARM 64.
            abiFilters += setOf("arm64-v8a")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("../../core/imagem/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

kotlin {
    jvmToolchain(21)
}

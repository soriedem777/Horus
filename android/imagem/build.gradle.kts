import java.io.File

plugins {
    id("com.android.library")
    alias(libs.plugins.kotlin.android)
}

// Motor de geração de imagem do Hórus (stable-diffusion.cpp).
// Módulo separado porque o stable-diffusion.cpp traz o próprio ggml, que não
// pode ser compilado no mesmo projeto CMake do llama.cpp do :app.

val ndkVersionPin = "27.2.12479018"

// Ferramentas do Vulkan (as mesmas que o :app usa). No GitHub Actions vêm das
// variáveis de ambiente do passo "Set up Vulkan toolchain". Sem elas, o motor
// é compilado só com processador.
val vulkanGlslc: String? = System.getenv("VULKAN_GLSLC")?.takeIf { File(it).exists() }
    ?: System.getenv("ANDROID_HOME")?.let { File("$it/ndk/$ndkVersionPin/shader-tools/linux-x86_64/glslc") }
        ?.takeIf { it.exists() }?.absolutePath
val vulkanInclude: String? = (System.getenv("VULKAN_HEADERS_DIR") ?: "/usr/include")
    .takeIf { File(it, "vulkan/vulkan.hpp").exists() }
val spirvInclude: String? = (System.getenv("SPIRV_HEADERS_INCLUDE_DIR") ?: "/usr/include")
    .takeIf { File(it, "spirv/unified1/spirv.hpp").exists() }
val spirvConfigDir: String? = System.getenv("SPIRV_HEADERS_DIR")
    ?: listOf("/usr/lib/cmake/SPIRV-Headers", "/usr/share/cmake/SPIRV-Headers")
        .firstOrNull { File(it, "SPIRV-HeadersConfig.cmake").exists() }
val comVulkan = vulkanGlslc != null && vulkanInclude != null && spirvInclude != null

android {
    namespace = "com.druk.imagem"
    compileSdk = libs.versions.compileSdk.get().toInt()
    ndkVersion = ndkVersionPin

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()

        externalNativeBuild {
            cmake {
                arguments += "-DCMAKE_BUILD_TYPE=Release"
                arguments += "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"
                arguments += "-DANDROID_STL=c++_static"
                if (comVulkan) {
                    arguments += "-DHORUS_SD_VULKAN=ON"
                    arguments += "-DVulkan_GLSLC_EXECUTABLE=$vulkanGlslc"
                    arguments += "-DVulkan_INCLUDE_DIR=$vulkanInclude"
                    arguments += "-DSPIRV_HEADERS_INCLUDE_DIR=$spirvInclude"
                    spirvConfigDir?.let { arguments += "-DSPIRV-Headers_DIR=$it" }
                    arguments += "-DCMAKE_FIND_ROOT_PATH_MODE_PACKAGE=BOTH"
                }
            }
        }

        ndk {
            // Gerar imagem no x86_64 (emuladores) não compensa: só ARM 64.
            abiFilters += setOf("arm64-v8a")
        }

        // O app mostra a opção "Usar placa de vídeo" só quando foi compilado com Vulkan.
        buildConfigField("boolean", "COM_VULKAN", comVulkan.toString())
    }

    buildFeatures {
        buildConfig = true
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

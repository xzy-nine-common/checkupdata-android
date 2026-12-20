plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    android {
        namespace = "github.xzynine.checkupdata"
        minSdk =
            libs.versions.minSdk
                .get()
                .toInt()

        optimization {
            consumerKeepRules.file("consumer-rules.pro")
        }

        lint {
            targetSdk = 36
        }
    }

    jvm()
    sourceSets {
        // Android 与 JVM 都是 JVM 平台，平台实现完全一致，集中在中间源集共享。
        // 默认模板不含 jvm+android 合成组，故重新应用模板后再手动加这一层。
        applyDefaultHierarchyTemplate()
        val jvmAndroidMain by creating {
            dependsOn(commonMain.get())
        }
        androidMain.get().dependsOn(jvmAndroidMain)
        jvmMain.get().dependsOn(jvmAndroidMain)

        commonMain.dependencies {
            // 公开签名（ReleaseInfo.toJson/fromJson 等）引用 kotlinx.serialization.json 类型
            api(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.semver)
        }

        androidMain.dependencies {
            implementation(libs.okhttp)
            implementation(libs.androidx.core.ktx)
            implementation(libs.bundles.kotlinx.coroutines)
        }

        jvmMain.dependencies {
            implementation(libs.okhttp)
            implementation(libs.kotlinx.coroutines.core)
        }

        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.core)
            implementation("com.squareup.okhttp3:mockwebserver3:5.4.0")
        }
    }
}

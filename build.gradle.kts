import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    java
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "com.hbuf.idea"
version = "1.4.0.0"

val localIdea = file(providers.gradleProperty("mcpIdePath").getOrElse("/opt/idea"))
val ideaJavac = listOf("jbr/bin/javac", "jbr/bin/javac.exe", "jbr/Contents/Home/bin/javac")
    .map(localIdea::resolve)
    .firstOrNull { it.isFile }
val verificationIdePaths = providers.gradleProperty("verificationIdePaths")
    .map { paths -> paths.split(',').map(String::trim) }
    .getOrElse(listOf(localIdea.absolutePath))

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        local(localIdea)
        bundledPlugin("com.intellij.mcpServer")
        bundledPlugin("intellij.structureView.plugin")
        bundledModule("intellij.spellchecker")
        testFramework(TestFrameworkType.Platform)
        pluginVerifier()
    }
    // Keep JSON template rendering and merging independent of IDE library visibility.
    implementation("com.fasterxml.jackson.core:jackson-core:2.23.0")
    testImplementation("junit:junit:4.13.2")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

ideaJavac?.let { javac ->
    tasks.withType<JavaCompile>().configureEach {
        options.isFork = true
        options.forkOptions.executable = javac.absolutePath
    }
}

sourceSets.main {
    java.srcDir("src/main/gen")
}

intellijPlatform {
    instrumentCode.set(false)
    buildSearchableOptions.set(false)
    sandboxContainer.set(layout.buildDirectory.dir("idea-sandbox"))

    pluginConfiguration {
        ideaVersion {
            sinceBuild.set("262")
            untilBuild.set("263.*")
        }
    }

    pluginVerification {
        // Existing installations use this ID for in-place updates.
        freeArgs.addAll("-mute", "ForbiddenPluginIdPrefix")
        ides {
            verificationIdePaths.forEach { path -> local(file(path)) }
        }
    }

    signing {
        certificateChain.set(providers.environmentVariable("CERTIFICATE_CHAIN"))
        privateKey.set(providers.environmentVariable("PRIVATE_KEY"))
        password.set(providers.environmentVariable("PRIVATE_KEY_PASSWORD"))
    }
    publishing {
        token.set(providers.environmentVariable("PUBLISH_TOKEN"))
    }
}

tasks.verifyPlugin {
    javaLauncher.set(runtimeLauncher)
}

tasks.check {
    dependsOn(tasks.verifyPlugin)
}

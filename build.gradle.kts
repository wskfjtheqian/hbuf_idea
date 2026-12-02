plugins {
    id("java")
    id("org.jetbrains.intellij") version "1.15.0"
}

group = "com.hbuf.idea"
version = "1.3.0.1"

repositories {
    mavenCentral()
}

val localIdea = file(providers.gradleProperty("mcpIdePath").getOrElse("/opt/idea"))

intellij {
    localPath.set(localIdea.absolutePath)
    configureDefaultDependencies.set(false)
    instrumentCode.set(false)
}

dependencies {
    compileOnly(fileTree(localIdea) {
        include(
            "lib/*.jar",
            "plugins/markdown/lib/**/*.jar",
            "plugins/mcpserver/lib/**/*.jar",
            "plugins/platform-structureView-plugin/lib/**/*.jar",
        )
    })
}

tasks.compileJava {
    val javac = listOf("jbr/bin/javac", "jbr/bin/javac.exe", "jbr/Contents/Home/bin/javac")
        .map(localIdea::resolve).firstOrNull { it.isFile }
        ?: throw GradleException("Set -PmcpIdePath to an IntelliJ IDEA 2026.2 installation that includes the JetBrains Runtime JDK.")
    options.isFork = true
    options.forkOptions.executable = javac.absolutePath
    options.release.set(17)
}

sourceSets.main {
    java.srcDir("src/main/gen")
}

tasks {
    buildSearchableOptions {
        enabled = false
    }
    patchPluginXml {
        sinceBuild.set("262")
        untilBuild.set("300.*")
    }

    signPlugin {
        certificateChain.set(System.getenv("CERTIFICATE_CHAIN"))
        privateKey.set(System.getenv("PRIVATE_KEY"))
        password.set(System.getenv("PRIVATE_KEY_PASSWORD"))
    }

    publishPlugin {
        token.set(System.getenv("PUBLISH_TOKEN"))
    }

}

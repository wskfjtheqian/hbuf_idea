import org.gradle.process.ExecOperations
import org.jetbrains.intellij.tasks.RunIdeTask
import java.util.Properties
import javax.inject.Inject

plugins {
    id("java")
    id("org.jetbrains.intellij") version "1.15.0"
}

group = "com.hbuf.idea"
version = "1.3.0.2"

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
            "plugins/mcpserver*/lib/**/*.jar",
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

// Gradle IntelliJ 1.x cannot parse the boot classpath argument in newer IDE launch metadata.
abstract class LaunchSandboxIde @Inject constructor(private val execOperations: ExecOperations) : Action<Task> {
    override fun execute(task: Task) {
        val runIde = task as RunIdeTask
        val ide = runIde.ideDir.get()
        val launcher = listOf("bin/idea64.exe", "MacOS/idea", "bin/idea", "bin/idea.sh")
            .map(ide::resolve).firstOrNull { it.isFile }
            ?: throw GradleException("No IntelliJ IDEA launcher found in $ide.")
        val sandboxSystem = runIde.systemDir.get()
        val propertiesFile = runIde.temporaryDir.resolve("idea.properties")
        val properties = Properties().apply {
            setProperty("idea.config.path", runIde.configDir.get().absolutePath)
            setProperty("idea.system.path", sandboxSystem.absolutePath)
            setProperty("idea.log.path", sandboxSystem.resolve("log").absolutePath)
            setProperty("idea.plugins.path", runIde.pluginsDir.get().asFile.absolutePath)
            setProperty("idea.required.plugins.id", runIde.requiredPluginIds.get().joinToString(","))
            setProperty("idea.plugin.in.sandbox.mode", "true")
            setProperty("idea.auto.reload.plugins", runIde.autoReloadPlugins.get().toString())
        }
        propertiesFile.outputStream().use { properties.store(it, null) }
        execOperations.exec {
            executable = launcher.absolutePath
            environment("IDEA_PROPERTIES", propertiesFile.absolutePath)
            args(runIde.args.orEmpty())
        }
    }
}

tasks.runIde {
    notCompatibleWithConfigurationCache("The native IDEA launcher reads the task's --args, which Gradle 8.2 does not restore here.")
    setActions(listOf(objects.newInstance<LaunchSandboxIde>()))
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

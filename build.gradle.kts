import me.modmuss50.mpp.ReleaseType
import me.modmuss50.mpp.platforms.modrinth.ModrinthEnvironment
import xyz.jpenilla.resourcefactory.fabric.Environment

plugins {
  alias(libs.plugins.indra)
  alias(libs.plugins.indraCheckstyle)
  alias(libs.plugins.indraLicenserSpotless)
  id("xyz.jpenilla.quiet-fabric-loom")
  alias(libs.plugins.modPublishPlugin)
  alias(libs.plugins.resourceFactoryFabricConvention)
}

val supportedMinecraftVersions = providers.gradleProperty("supported_minecraft_versions").get().split(',')

dependencies {
  minecraft(libs.minecraft)
  implementation(libs.fabricLoader)
  implementation(libs.fabricApi)

  implementation(libs.bundles.jline)
  include(libs.bundles.jline)
  implementation(libs.bundles.pearl)
  include(libs.bundles.pearl)

  implementation(libs.adventurePlatformFabric)

  transitiveInclude(libs.configurateHocon) {
    exclude("net.kyori", "option") // provided by adventure-platform-fabric
  }
  implementation(libs.configurateHocon) {
    exclude("net.kyori", "option") // provided by adventure-platform-fabric
  }
}

indra {
  javaVersions().target(25)
}

fabricModJson {
  name = "Better Fabric Console"
  author("jmp")
  val githubUrl = "https://github.com/jpenilla/better-fabric-console"
  contact {
    homepage = githubUrl
    sources = githubUrl
    issues = "$githubUrl/issues"
  }
  mitLicense()
  icon("assets/better-fabric-console/icon.png")
  environment = Environment.SERVER
  mainEntrypoint("xyz.jpenilla.betterfabricconsole.BetterFabricConsole")
  entrypoint("preLaunch", "xyz.jpenilla.betterfabricconsole.BetterFabricConsolePreLaunch")
  mixin("better-fabric-console.mixins.json")
  depends("fabricloader", ">=${libs.versions.fabric.loader.get()}")
  depends("fabric-api", "*")
  depends("minecraft", "~26.4")
  depends("adventure-platform-fabric", "*")
  breaks("better_log4j_config", "*")
  breaks("jline4mcdsrv", "*")
}

tasks {
  jar {
    from("LICENSE")
  }
}

publishMods.modrinth {
  projectId = "Y8o1j1Sf"
  type = ReleaseType.STABLE
  file = tasks.jar.flatMap { it.archiveFile }
  changelog = providers.environmentVariable("RELEASE_NOTES")
  accessToken = providers.environmentVariable("MODRINTH_TOKEN")
  minecraftVersions.addAll(supportedMinecraftVersions)
  modLoaders.add("fabric")
  environment = ModrinthEnvironment.DEDICATED_SERVER_ONLY
  requires("fabric-api")
  requires("adventure-platform-mod")
  incompatible("better-log4j-config")
  incompatible("jline4mcdsrv")
}

plugins {
  id("squaremap.platform.mod")
  id("net.fabricmc.fabric-loom")
}

loom {
  nestJars(tasks.shadowJar, configurations.named("include"))
}

val platformExt = extensions.getByType<SquaremapPlatformExtension>()
platformExt.productionJar = tasks.shadowJar.flatMap { it.archiveFile }

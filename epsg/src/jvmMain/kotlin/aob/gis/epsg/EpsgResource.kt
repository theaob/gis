package aob.gis.epsg

/** Reads the register that comes in the JAR. It takes some hundredths of a second, so keep the result. */
public fun EpsgRegister.Companion.load(): EpsgRegister =
    read(checkNotNull(EpsgRegister::class.java.getResourceAsStream("/epsg.txt")) { "epsg.txt is missing" }.use { it.readBytes().decodeToString() })

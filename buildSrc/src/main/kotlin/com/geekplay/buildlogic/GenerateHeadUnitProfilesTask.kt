package com.geekplay.buildlogic

import java.io.File
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

/**
 * Generates an immutable Kotlin profile index from the repository-owned vehicle profile schema.
 *
 * The generator is deliberately build-time only: production never scans files, loads classes by
 * name or reflects over profile implementations. The parser accepts only the narrow schema used by
 * this project and fails the build on unknown fields, duplicate identities or invalid inheritance.
 */
abstract class GenerateHeadUnitProfilesTask : DefaultTask() {
    @get:InputFile
    abstract val schemaFile: RegularFileProperty

    @get:Input
    abstract val packageName: Property<String>

    @get:Input
    abstract val objectName: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val schema = HeadUnitProfileSchemaParser.parse(schemaFile.get().asFile.readText())
        val output = outputDirectory.get().asFile
            .resolve(packageName.get().replace('.', File.separatorChar))
            .resolve("${objectName.get()}.kt")
        output.parentFile.mkdirs()
        output.writeText(
            HeadUnitProfileKotlinGenerator.generate(
                packageName = packageName.get(),
                objectName = objectName.get(),
                schema = schema,
            ),
        )
    }
}

internal data class HeadUnitProfileSchema(
    val schemaVersion: Int,
    val manufacturers: List<Manufacturer>,
    val platforms: List<Platform>,
    val models: List<Model>,
    val variants: List<Variant>,
) {
    data class Manufacturer(
        val id: String,
        val facts: Facts = Facts(),
    )

    data class Platform(
        val manufacturer: String,
        val id: String,
        val systemFamily: String,
        val facts: Facts = Facts(),
    )

    data class Model(
        val manufacturer: String,
        val platform: String,
        val id: String,
        val facts: Facts = Facts(),
    )

    data class Variant(
        val profileId: String,
        val manufacturer: String,
        val platform: String,
        val model: String,
        val systemFamily: String,
        val variant: String = "default",
        val facts: Facts = Facts(),
        val androidBuild: AndroidBuild? = null,
    )

    data class AndroidBuild(
        val manufacturers: List<String> = emptyList(),
        val brands: List<String> = emptyList(),
        val models: List<String> = emptyList(),
        val products: List<String> = emptyList(),
        val devices: List<String> = emptyList(),
        val fingerprintPrefixes: List<String> = emptyList(),
        val displayContains: List<String> = emptyList(),
        val minApiLevel: Int? = null,
        val maxApiLevel: Int? = null,
    )

    data class Facts(
        val display: Display? = null,
        val presentation: Presentation? = null,
        val performance: Performance? = null,
        val capabilities: List<String> = emptyList(),
        val vehicle: Vehicle? = null,
        val audio: Audio? = null,
        val video: Video? = null,
    )

    data class Video(
        val hevcEnabledByDefault: Boolean,
        val carPlayResolutionStep: Int? = null,
        val carLifeResolutionStep: Int? = null,
    )

    data class Audio(
        val media: Int? = null,
        val navigation: AudioRoute = AudioRoute(requestFocus = true),
        val assistant: AudioRoute = AudioRoute(),
        val phone: AudioRoute = AudioRoute(),
        val downmixToMono: Boolean = false,
    )

    data class AudioRoute(val channel: Int? = null, val requestFocus: Boolean = false)

    data class Display(
        val widthPixels: Int? = null,
        val heightPixels: Int? = null,
        val orientation: String = "ADAPTIVE",
    )

    data class Presentation(
        val defaultVehicleName: String? = null,
        val defaultDarkAppearance: Boolean = false,
    )

    data class Performance(
        val mainMediaAudioBufferDurationMs: Int = 300,
        val targetVideoFrameRate: Int = 30,
    )

    data class Vehicle(
        val type: String,
    )
}

internal object HeadUnitProfileSchemaParser {
    fun parse(json: String): HeadUnitProfileSchema {
        val root = JsonParser(json).parse().objectValue("$")
        root.requireOnly(
            "$",
            "schemaVersion",
            "manufacturers",
            "platforms",
            "models",
            "variants",
        )
        val schemaVersion = root.int("schemaVersion", "$")
        if (schemaVersion != CURRENT_SCHEMA_VERSION) {
            throw GradleException(
                "Unsupported head-unit profile schema $schemaVersion; " +
                    "expected $CURRENT_SCHEMA_VERSION",
            )
        }
        val schema = HeadUnitProfileSchema(
            schemaVersion = schemaVersion,
            manufacturers = root.array("manufacturers", "$").mapIndexed { index, value ->
                parseManufacturer(value, "$.manufacturers[$index]")
            },
            platforms = root.array("platforms", "$").mapIndexed { index, value ->
                parsePlatform(value, "$.platforms[$index]")
            },
            models = root.array("models", "$").mapIndexed { index, value ->
                parseModel(value, "$.models[$index]")
            },
            variants = root.array("variants", "$").mapIndexed { index, value ->
                parseVariant(value, "$.variants[$index]")
            },
        )
        validate(schema)
        return schema
    }

    private fun parseManufacturer(
        value: JsonValue,
        path: String,
    ): HeadUnitProfileSchema.Manufacturer {
        val node = value.objectValue(path)
        node.requireOnly(path, "id", "facts")
        return HeadUnitProfileSchema.Manufacturer(
            id = node.id("id", path),
            facts = node.optionalFacts(path),
        )
    }

    private fun parsePlatform(
        value: JsonValue,
        path: String,
    ): HeadUnitProfileSchema.Platform {
        val node = value.objectValue(path)
        node.requireOnly(path, "manufacturer", "id", "systemFamily", "facts")
        return HeadUnitProfileSchema.Platform(
            manufacturer = node.id("manufacturer", path),
            id = node.id("id", path),
            systemFamily = node.id("systemFamily", path),
            facts = node.optionalFacts(path),
        )
    }

    private fun parseModel(
        value: JsonValue,
        path: String,
    ): HeadUnitProfileSchema.Model {
        val node = value.objectValue(path)
        node.requireOnly(path, "manufacturer", "platform", "id", "facts")
        return HeadUnitProfileSchema.Model(
            manufacturer = node.id("manufacturer", path),
            platform = node.id("platform", path),
            id = node.id("id", path),
            facts = node.optionalFacts(path),
        )
    }

    private fun parseVariant(
        value: JsonValue,
        path: String,
    ): HeadUnitProfileSchema.Variant {
        val node = value.objectValue(path)
        node.requireOnly(
            path,
            "profileId",
            "manufacturer",
            "platform",
            "model",
            "systemFamily",
            "variant",
            "facts",
            "androidBuild",
        )
        return HeadUnitProfileSchema.Variant(
            profileId = node.profileId("profileId", path),
            manufacturer = node.id("manufacturer", path),
            platform = node.id("platform", path),
            model = node.id("model", path),
            systemFamily = node.id("systemFamily", path),
            variant = node.optionalId("variant", path) ?: "default",
            facts = node.optionalFacts(path),
            androidBuild = node["androidBuild"]?.let {
                parseAndroidBuild(it, "$path.androidBuild")
            },
        )
    }

    private fun parseAndroidBuild(
        value: JsonValue,
        path: String,
    ): HeadUnitProfileSchema.AndroidBuild {
        val node = value.objectValue(path)
        node.requireOnly(
            path,
            "manufacturers",
            "brands",
            "models",
            "products",
            "devices",
            "fingerprintPrefixes",
            "displayContains",
            "minApiLevel",
            "maxApiLevel",
        )
        fun values(name: String): List<String> =
            node[name]?.arrayValue("$path.$name")
                ?.mapIndexed { index, item ->
                    item.stringValue("$path.$name[$index]").also { entry ->
                        if (entry.isBlank() || entry != entry.trim()) {
                            throw GradleException(
                                "$path.$name[$index] must be non-blank and trimmed",
                            )
                        }
                    }
                }
                ?.also { entries ->
                    if (entries.distinctBy(String::lowercase).size != entries.size) {
                        throw GradleException("$path.$name contains duplicates")
                    }
                }
                ?: emptyList()

        val minApiLevel = node.optionalInt("minApiLevel", path)
        val maxApiLevel = node.optionalInt("maxApiLevel", path)
        if (minApiLevel != null && minApiLevel <= 0) {
            throw GradleException("$path.minApiLevel must be positive")
        }
        if (maxApiLevel != null && maxApiLevel <= 0) {
            throw GradleException("$path.maxApiLevel must be positive")
        }
        if (minApiLevel != null && maxApiLevel != null && minApiLevel > maxApiLevel) {
            throw GradleException("$path API level range is inverted")
        }
        return HeadUnitProfileSchema.AndroidBuild(
            manufacturers = values("manufacturers"),
            brands = values("brands"),
            models = values("models"),
            products = values("products"),
            devices = values("devices"),
            fingerprintPrefixes = values("fingerprintPrefixes"),
            displayContains = values("displayContains"),
            minApiLevel = minApiLevel,
            maxApiLevel = maxApiLevel,
        ).also { build ->
            if (
                build.models.isEmpty() &&
                build.devices.isEmpty() &&
                build.fingerprintPrefixes.isEmpty()
            ) {
                throw GradleException(
                    "$path requires models, devices or fingerprintPrefixes",
                )
            }
        }
    }

    private fun Map<String, JsonValue>.optionalFacts(
        parentPath: String,
    ): HeadUnitProfileSchema.Facts {
        val value = this["facts"] ?: return HeadUnitProfileSchema.Facts()
        val path = "$parentPath.facts"
        val node = value.objectValue(path)
        node.requireOnly(
            path,
            "display",
            "presentation",
            "performance",
            "capabilities",
            "vehicle",
            "audio",
            "video",
        )
        return HeadUnitProfileSchema.Facts(
            display = node["display"]?.let { parseDisplay(it, "$path.display") },
            presentation = node["presentation"]?.let {
                parsePresentation(it, "$path.presentation")
            },
            performance = node["performance"]?.let {
                parsePerformance(it, "$path.performance")
            },
            capabilities = node["capabilities"]?.arrayValue("$path.capabilities")
                ?.mapIndexed { index, item ->
                    item.stringValue("$path.capabilities[$index]")
                        .also { capability ->
                            requireEnum(capability, HEAD_UNIT_CAPABILITIES, "$path.capabilities[$index]")
                        }
                }
                ?: emptyList(),
            vehicle = node["vehicle"]?.let {
                parseVehicle(it, "$path.vehicle")
            },
            audio = node["audio"]?.let { parseAudio(it, "$path.audio") },
            video = node["video"]?.let {
                val fields = it.objectValue("$path.video")
                fields.requireOnly(
                    "$path.video",
                    "hevcEnabledByDefault",
                    "carPlayResolutionStep",
                    "carLifeResolutionStep",
                )
                fun step(name: String): Int? =
                    fields.optionalInt(name, "$path.video").also { value ->
                        if (value != null && value !in VIDEO_RESOLUTION_STEPS) {
                            throw GradleException(
                                "$path.video.$name must be one of $VIDEO_RESOLUTION_STEPS",
                            )
                        }
                    }
                HeadUnitProfileSchema.Video(
                    hevcEnabledByDefault = fields.optionalBoolean(
                        "hevcEnabledByDefault",
                        "$path.video",
                    ) ?: throw GradleException("$path.video.hevcEnabledByDefault is required"),
                    carPlayResolutionStep = step("carPlayResolutionStep"),
                    carLifeResolutionStep = step("carLifeResolutionStep"),
                )
            },
        )
    }

    private fun parseAudio(value: JsonValue, path: String): HeadUnitProfileSchema.Audio {
        val node = value.objectValue(path)
        node.requireOnly(path, "media", "navigation", "assistant", "phone", "downmixToMono")
        fun route(name: String, focusDefault: Boolean): HeadUnitProfileSchema.AudioRoute {
            val fields = node[name]?.objectValue("$path.$name") ?: emptyMap()
            fields.requireOnly("$path.$name", "channel", "requestFocus")
            val channel = fields.optionalInt("channel", "$path.$name")
            if (channel != null && channel !in 0..19) throw GradleException("$path.$name.channel must be in 0..19")
            return HeadUnitProfileSchema.AudioRoute(channel, fields.optionalBoolean("requestFocus", "$path.$name") ?: focusDefault)
        }
        val media = node["media"]?.objectValue("$path.media")?.let { fields ->
            fields.requireOnly("$path.media", "channel")
            fields.optionalInt("channel", "$path.media")?.also {
                if (it !in 0..19) throw GradleException("$path.media.channel must be in 0..19")
            }
        }
        return HeadUnitProfileSchema.Audio(
            media = media,
            navigation = route("navigation", true),
            assistant = route("assistant", false),
            phone = route("phone", false),
            downmixToMono = node.optionalBoolean("downmixToMono", path) ?: false,
        )
    }

    private fun parseDisplay(
        value: JsonValue,
        path: String,
    ): HeadUnitProfileSchema.Display {
        val node = value.objectValue(path)
        node.requireOnly(path, "widthPixels", "heightPixels", "orientation")
        val width = node.optionalInt("widthPixels", path)
        val height = node.optionalInt("heightPixels", path)
        if ((width == null) != (height == null)) {
            throw GradleException("$path must provide both widthPixels and heightPixels")
        }
        if (width != null && (width <= 0 || requireNotNull(height) <= 0)) {
            throw GradleException("$path dimensions must be positive")
        }
        val orientation = node.optionalString("orientation", path) ?: "ADAPTIVE"
        requireEnum(orientation, ORIENTATIONS, "$path.orientation")
        return HeadUnitProfileSchema.Display(width, height, orientation)
    }

    private fun parsePresentation(
        value: JsonValue,
        path: String,
    ): HeadUnitProfileSchema.Presentation {
        val node = value.objectValue(path)
        node.requireOnly(path, "defaultVehicleName", "defaultDarkAppearance")
        val name = node.optionalString("defaultVehicleName", path)
        if (name != null && (name.isBlank() || name != name.trim())) {
            throw GradleException("$path.defaultVehicleName must be non-blank and trimmed")
        }
        return HeadUnitProfileSchema.Presentation(
            defaultVehicleName = name,
            defaultDarkAppearance =
                node.optionalBoolean("defaultDarkAppearance", path) ?: false,
        )
    }

    private fun parsePerformance(
        value: JsonValue,
        path: String,
    ): HeadUnitProfileSchema.Performance {
        val node = value.objectValue(path)
        node.requireOnly(path, "mainMediaAudioBufferDurationMs", "targetVideoFrameRate")
        val audioBuffer = node.optionalInt("mainMediaAudioBufferDurationMs", path) ?: 300
        val frameRate = node.optionalInt("targetVideoFrameRate", path) ?: 30
        if (audioBuffer <= 0 || frameRate <= 0) {
            throw GradleException("$path performance values must be positive")
        }
        return HeadUnitProfileSchema.Performance(audioBuffer, frameRate)
    }

    private fun parseVehicle(
        value: JsonValue,
        path: String,
    ): HeadUnitProfileSchema.Vehicle {
        val node = value.objectValue(path)
        node.requireOnly(path, "type")
        val type = node.string("type", path)
        requireEnum(type, setOf("COMBUSTION", "HYBRID", "ELECTRIC"), "$path.type")
        return HeadUnitProfileSchema.Vehicle(type)
    }

    private fun validate(schema: HeadUnitProfileSchema) {
        requireUnique(schema.manufacturers.map { it.id }, "manufacturer")
        requireUnique(schema.platforms.map { it.manufacturer to it.id }, "platform")
        requireUnique(
            schema.models.map { Triple(it.manufacturer, it.platform, it.id) },
            "model",
        )
        requireUnique(schema.variants.map { it.profileId }, "variant profile ID")
        requireUnique(
            schema.variants.map {
                listOf(
                    it.manufacturer,
                    it.platform,
                    it.model,
                    it.systemFamily,
                    it.variant,
                )
            },
            "variant identity",
        )
        val manufacturers = schema.manufacturers.associateBy { it.id }
        val platforms = schema.platforms.associateBy { it.manufacturer to it.id }
        val models = schema.models.associateBy { Triple(it.manufacturer, it.platform, it.id) }
        schema.platforms.forEach { platform ->
            if (platform.manufacturer !in manufacturers) {
                throw GradleException(
                    "Platform ${platform.id} has no manufacturer ${platform.manufacturer}",
                )
            }
        }
        schema.models.forEach { model ->
            if ((model.manufacturer to model.platform) !in platforms) {
                throw GradleException(
                    "Model ${model.id} has no platform " +
                        "${model.manufacturer}/${model.platform}",
                )
            }
        }
        schema.variants.forEach { variant ->
            val platform = platforms[variant.manufacturer to variant.platform]
                ?: throw GradleException(
                    "Variant ${variant.profileId} has no platform " +
                        "${variant.manufacturer}/${variant.platform}",
                )
            if (platform.systemFamily != variant.systemFamily) {
                throw GradleException(
                    "Variant ${variant.profileId} system family does not match its platform",
                )
            }
            if (Triple(variant.manufacturer, variant.platform, variant.model) !in models) {
                throw GradleException(
                    "Variant ${variant.profileId} has no model " +
                        "${variant.manufacturer}/${variant.platform}/${variant.model}",
                )
            }
            val facts = listOf(
                manufacturers.getValue(variant.manufacturer).facts,
                platform.facts,
                models.getValue(
                    Triple(variant.manufacturer, variant.platform, variant.model),
                ).facts,
                variant.facts,
            )
            val capabilities = facts.flatMap { it.capabilities }
            val effectiveAudio = facts.asReversed().firstNotNullOfOrNull { it.audio }
            if ("OEM_NAVIGATION_MIXING" in capabilities && effectiveAudio == null) {
                throw GradleException("Variant ${variant.profileId} needs audio.navigation for OEM_NAVIGATION_MIXING")
            }
            val duplicateCapabilities = capabilities
                .groupingBy { it }
                .eachCount()
                .filterValues { it > 1 }
                .keys
            if (duplicateCapabilities.isNotEmpty()) {
                throw GradleException(
                    "Variant ${variant.profileId} has ambiguous capability ownership: " +
                        duplicateCapabilities.sorted(),
                )
            }
        }
        requireUnique(
            schema.variants.mapNotNull { variant ->
                variant.androidBuild?.let { build ->
                    listOf(
                        build.manufacturers,
                        build.brands,
                        build.models,
                        build.products,
                        build.devices,
                        build.fingerprintPrefixes,
                        build.displayContains,
                        listOf(build.minApiLevel, build.maxApiLevel),
                    )
                }
            },
            "Android build match",
        )
        val matchedVariants = schema.variants.filter { it.androidBuild != null }
        matchedVariants.forEachIndexed { index, first ->
            matchedVariants.drop(index + 1).forEach { second ->
                if (
                    requireNotNull(first.androidBuild)
                        .overlaps(requireNotNull(second.androidBuild))
                ) {
                    throw GradleException(
                        "Head-unit Android build matches overlap: " +
                            "${first.profileId} and ${second.profileId}",
                    )
                }
            }
        }
    }

    private fun HeadUnitProfileSchema.AndroidBuild.overlaps(
        other: HeadUnitProfileSchema.AndroidBuild,
    ): Boolean =
        manufacturers.exactScopeOverlaps(other.manufacturers) &&
            brands.exactScopeOverlaps(other.brands) &&
            models.exactScopeOverlaps(other.models) &&
            products.exactScopeOverlaps(other.products) &&
            devices.exactScopeOverlaps(other.devices) &&
            fingerprintPrefixes.prefixScopeOverlaps(other.fingerprintPrefixes) &&
            apiRangeOverlaps(other)

    private fun List<String>.exactScopeOverlaps(other: List<String>): Boolean =
        isEmpty() ||
            other.isEmpty() ||
            any { first ->
                other.any { second -> first.equals(second, ignoreCase = true) }
            }

    private fun List<String>.prefixScopeOverlaps(other: List<String>): Boolean =
        isEmpty() ||
            other.isEmpty() ||
            any { first ->
                other.any { second ->
                    first.startsWith(second, ignoreCase = true) ||
                        second.startsWith(first, ignoreCase = true)
                }
            }

    private fun HeadUnitProfileSchema.AndroidBuild.apiRangeOverlaps(
        other: HeadUnitProfileSchema.AndroidBuild,
    ): Boolean {
        val start = maxOf(minApiLevel ?: Int.MIN_VALUE, other.minApiLevel ?: Int.MIN_VALUE)
        val end = minOf(maxApiLevel ?: Int.MAX_VALUE, other.maxApiLevel ?: Int.MAX_VALUE)
        return start <= end
    }

    private fun requireUnique(values: List<Any>, label: String) {
        val duplicates = values.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        if (duplicates.isNotEmpty()) {
            throw GradleException("Duplicate head-unit $label: $duplicates")
        }
    }

    private fun requireEnum(value: String, allowed: Set<String>, path: String) {
        if (value !in allowed) {
            throw GradleException("$path has unsupported value $value")
        }
    }

    private fun Map<String, JsonValue>.requireOnly(path: String, vararg allowed: String) {
        val unknown = keys - allowed.toSet()
        if (unknown.isNotEmpty()) {
            throw GradleException("$path contains unknown fields: ${unknown.sorted()}")
        }
    }

    private fun Map<String, JsonValue>.id(name: String, path: String): String =
        string(name, path).also { value ->
            if (!ID.matches(value)) throw GradleException("$path.$name is not a valid ID")
        }

    private fun Map<String, JsonValue>.profileId(name: String, path: String): String =
        string(name, path).also { value ->
            if (!PROFILE_ID.matches(value)) {
                throw GradleException("$path.$name is not a valid profile ID")
            }
        }

    private fun Map<String, JsonValue>.optionalId(name: String, path: String): String? =
        optionalString(name, path)?.also { value ->
            if (!ID.matches(value)) throw GradleException("$path.$name is not a valid ID")
        }

    private fun Map<String, JsonValue>.string(name: String, path: String): String =
        this[name]?.stringValue("$path.$name")
            ?: throw GradleException("$path.$name is required")

    private fun Map<String, JsonValue>.optionalString(name: String, path: String): String? =
        this[name]?.stringValue("$path.$name")

    private fun Map<String, JsonValue>.int(name: String, path: String): Int =
        this[name]?.intValue("$path.$name")
            ?: throw GradleException("$path.$name is required")

    private fun Map<String, JsonValue>.optionalInt(name: String, path: String): Int? =
        this[name]?.intValue("$path.$name")

    private fun Map<String, JsonValue>.optionalBoolean(name: String, path: String): Boolean? =
        this[name]?.booleanValue("$path.$name")

    private fun Map<String, JsonValue>.array(name: String, path: String): List<JsonValue> =
        this[name]?.arrayValue("$path.$name")
            ?: throw GradleException("$path.$name is required")

    private const val CURRENT_SCHEMA_VERSION = 8
    private val VIDEO_RESOLUTION_STEPS = setOf(3, 5, 7, 8, 10)
    private val ID = Regex("[a-z0-9]+(?:[a-z0-9-]*[a-z0-9])?")
    private val PROFILE_ID = Regex("[a-z0-9]+(?:[a-z0-9.-]*[a-z0-9])?")
    private val ORIENTATIONS = setOf("ADAPTIVE", "FIXED_LANDSCAPE", "FIXED_PORTRAIT")
    private val HEAD_UNIT_CAPABILITIES = setOf(
        "PLATFORM_VOICE_INPUT_SOURCE",
        "EXTERNAL_WIRELESS_BLUETOOTH",
        "OEM_PRIVATE_SOFT_AP_CONTROL",
        "OEM_NAVIGATION_MIXING",
        "HUD_NAVIGATION",
        "PLATFORM_MEDIA_INPUT_SOURCE",
        "VEHICLE_STATUS",
        "DAYTIME_RUNNING_LIGHT_CONTROL",
        "EXTERNAL_PROJECTION_CONTROLLER_MAINTENANCE",
    )
}

internal object HeadUnitProfileKotlinGenerator {
    fun generate(
        packageName: String,
        objectName: String,
        schema: HeadUnitProfileSchema,
    ): String = buildString {
        appendLine("package $packageName")
        appendLine()
        appendLine("import com.geekplay.vehicle.DisplaySize")
        appendLine("import com.geekplay.vehicle.audio.AudioOutputSettings")
        appendLine("import com.geekplay.vehicle.audio.AudioOutputRoute")
        appendLine("import com.geekplay.vehicle.HeadUnitVideoProfile")
        appendLine("import com.geekplay.vehicle.HeadUnitCapability")
        appendLine("import com.geekplay.vehicle.HeadUnitDisplayProfile")
        appendLine("import com.geekplay.vehicle.HeadUnitFact")
        appendLine("import com.geekplay.vehicle.HeadUnitIdentity")
        appendLine("import com.geekplay.vehicle.HeadUnitManufacturerId")
        appendLine("import com.geekplay.vehicle.HeadUnitManufacturerRegistration")
        appendLine("import com.geekplay.vehicle.HeadUnitModelId")
        appendLine("import com.geekplay.vehicle.HeadUnitModelProfileRegistration")
        appendLine("import com.geekplay.vehicle.HeadUnitOrientation")
        appendLine("import com.geekplay.vehicle.HeadUnitPerformanceProfile")
        appendLine("import com.geekplay.vehicle.HeadUnitPlatformArchitectureId")
        appendLine("import com.geekplay.vehicle.HeadUnitPlatformProfileRegistration")
        appendLine("import com.geekplay.vehicle.HeadUnitPresentationProfile")
        appendLine("import com.geekplay.vehicle.HeadUnitProfileFacts")
        appendLine("import com.geekplay.vehicle.HeadUnitProfileId")
        appendLine("import com.geekplay.vehicle.HeadUnitSystemFamilyId")
        appendLine("import com.geekplay.vehicle.HeadUnitVariantId")
        appendLine("import com.geekplay.vehicle.HeadUnitVariantRegistration")
        appendLine("import com.geekplay.vehicle.ProductHeadUnitProfileCatalog")
        appendLine("import com.geekplay.vehicle.VehicleProfile")
        appendLine("import com.geekplay.vehicle.VehicleType")
        appendLine("import com.geekplay.platform.host.HeadUnitBuildIdentity")
        appendLine("import com.geekplay.platform.host.HeadUnitBuildProfileMatch")
        appendLine()
        appendLine("/** Generated from the validated head-unit profile schema. Do not edit. */")
        appendLine("internal object $objectName {")
        appendLine("    const val SCHEMA_VERSION: Int = ${schema.schemaVersion}")
        appendLine()
        appendLine("    val catalog: ProductHeadUnitProfileCatalog = ProductHeadUnitProfileCatalog(")
        appendLine("        manufacturers = listOf(")
        schema.manufacturers.forEach { manufacturer ->
            appendLine("            HeadUnitManufacturerRegistration(")
            appendLine(
                "                manufacturer = HeadUnitManufacturerId(" +
                    "${manufacturer.id.kotlinString()}),",
            )
            appendFacts(manufacturer.facts, "                ")
            appendLine("            ),")
        }
        appendLine("        ),")
        appendLine("        platforms = listOf(")
        schema.platforms.forEach { platform ->
            appendLine("            HeadUnitPlatformProfileRegistration(")
            appendLine(
                "                manufacturer = HeadUnitManufacturerId(" +
                    "${platform.manufacturer.kotlinString()}),",
            )
            appendLine(
                "                platformArchitecture = HeadUnitPlatformArchitectureId(" +
                    "${platform.id.kotlinString()}),",
            )
            appendLine(
                "                systemFamily = HeadUnitSystemFamilyId(" +
                    "${platform.systemFamily.kotlinString()}),",
            )
            appendFacts(platform.facts, "                ")
            appendLine("            ),")
        }
        appendLine("        ),")
        appendLine("        models = listOf(")
        schema.models.forEach { model ->
            appendLine("            HeadUnitModelProfileRegistration(")
            appendLine(
                "                manufacturer = HeadUnitManufacturerId(" +
                    "${model.manufacturer.kotlinString()}),",
            )
            appendLine(
                "                platformArchitecture = HeadUnitPlatformArchitectureId(" +
                    "${model.platform.kotlinString()}),",
            )
            appendLine("                model = HeadUnitModelId(${model.id.kotlinString()}),")
            appendFacts(model.facts, "                ")
            appendLine("            ),")
        }
        appendLine("        ),")
        appendLine("        variants = listOf(")
        schema.variants.forEach { variant ->
            appendLine("            HeadUnitVariantRegistration(")
            appendLine(
                "                id = HeadUnitProfileId(${variant.profileId.kotlinString()}),",
            )
            appendLine("                identity = HeadUnitIdentity(")
            appendLine(
                "                    manufacturer = HeadUnitManufacturerId(" +
                    "${variant.manufacturer.kotlinString()}),",
            )
            appendLine(
                "                    platformArchitecture = HeadUnitPlatformArchitectureId(" +
                    "${variant.platform.kotlinString()}),",
            )
            appendLine(
                "                    model = HeadUnitModelId(${variant.model.kotlinString()}),",
            )
            appendLine(
                "                    systemFamily = HeadUnitSystemFamilyId(" +
                    "${variant.systemFamily.kotlinString()}),",
            )
            appendLine(
                "                    variant = HeadUnitVariantId(" +
                    "${variant.variant.kotlinString()}),",
            )
            appendLine("                ),")
            appendFacts(variant.facts, "                ")
            appendLine("            ),")
        }
        appendLine("        ),")
        appendLine("    )")
        appendLine()
        appendLine("    val androidBuildMatches: List<HeadUnitBuildProfileMatch> = listOf(")
        schema.variants.forEach { variant ->
            variant.androidBuild?.let { match ->
                appendLine("        HeadUnitBuildProfileMatch(")
                appendLine(
                    "            profileId = HeadUnitProfileId(" +
                        "${variant.profileId.kotlinString()}),",
                )
                appendStringSet("manufacturers", match.manufacturers, "            ")
                appendStringSet("brands", match.brands, "            ")
                appendStringSet("models", match.models, "            ")
                appendStringSet("products", match.products, "            ")
                appendStringSet("devices", match.devices, "            ")
                appendStringSet(
                    "fingerprintPrefixes",
                    match.fingerprintPrefixes,
                    "            ",
                )
                appendStringSet("displayContains", match.displayContains, "            ")
                match.minApiLevel?.let {
                    appendLine("            minApiLevel = $it,")
                }
                match.maxApiLevel?.let {
                    appendLine("            maxApiLevel = $it,")
                }
                appendLine("        ),")
            }
        }
        appendLine("    )")
        appendLine()
        appendLine(
            "    fun profileFor(buildIdentity: HeadUnitBuildIdentity) = " +
                "androidBuildMatches.singleOrNull { it.matches(buildIdentity) }" +
                "?.let { catalog.byId(it.profileId) }",
        )
        appendLine("}")
    }

    private fun StringBuilder.appendStringSet(
        name: String,
        values: List<String>,
        indent: String,
    ) {
        if (values.isEmpty()) return
        appendLine("${indent}$name = setOf(")
        values.forEach { appendLine("$indent    ${it.kotlinString()},") }
        appendLine("$indent),")
    }

    private fun StringBuilder.appendFacts(
        facts: HeadUnitProfileSchema.Facts,
        indent: String,
    ) {
        if (facts == HeadUnitProfileSchema.Facts()) return
        appendLine("${indent}facts = HeadUnitProfileFacts(")
        facts.display?.let { display ->
            appendLine("${indent}    display = HeadUnitFact.Override(")
            appendLine("${indent}        HeadUnitDisplayProfile(")
            if (display.widthPixels != null) {
                appendLine(
                    "${indent}            referenceSize = DisplaySize(" +
                        "${display.widthPixels}, ${display.heightPixels}),",
                )
            }
            appendLine(
                "${indent}            orientation = " +
                    "HeadUnitOrientation.${display.orientation},",
            )
            appendLine("${indent}        ),")
            appendLine("${indent}    ),")
        }
        facts.presentation?.let { presentation ->
            appendLine("${indent}    presentation = HeadUnitFact.Override(")
            appendLine(
                "${indent}        HeadUnitPresentationProfile(" +
                    "defaultVehicleName = ${presentation.defaultVehicleName.kotlinNullableString()}, " +
                    "defaultDarkAppearance = ${presentation.defaultDarkAppearance}),",
            )
            appendLine("${indent}    ),")
        }
        facts.performance?.let { performance ->
            appendLine("${indent}    performance = HeadUnitFact.Override(")
            appendLine("${indent}        HeadUnitPerformanceProfile(")
            appendLine(
                "${indent}            mainMediaAudioBufferDurationMs = " +
                    "${performance.mainMediaAudioBufferDurationMs},",
            )
            appendLine(
                "${indent}            targetVideoFrameRate = " +
                    "${performance.targetVideoFrameRate},",
            )
            appendLine("${indent}        ),")
            appendLine("${indent}    ),")
        }
        facts.audio?.let { audio ->
            appendLine("${indent}    audio = HeadUnitFact.Override(")
            appendLine("${indent}        AudioOutputSettings(")
            appendLine("${indent}            media = ${audio.media},")
            listOf("navigation" to audio.navigation, "assistant" to audio.assistant, "phone" to audio.phone).forEach { (role, route) ->
                appendLine("${indent}            $role = AudioOutputRoute(channel = ${route.channel}, requestFocus = ${route.requestFocus}),")
            }
            if (audio.downmixToMono) {
                appendLine("${indent}            downmixToMono = true,")
            }
            appendLine("${indent}        ),")
            appendLine("${indent}    ),")
        }
        facts.video?.let { video ->
            appendLine("${indent}    video = HeadUnitFact.Override(")
            appendLine("${indent}        HeadUnitVideoProfile(")
            appendLine("${indent}            hevcEnabledByDefault = ${video.hevcEnabledByDefault},")
            video.carPlayResolutionStep?.let {
                appendLine("${indent}            carPlayResolutionStep = $it,")
            }
            video.carLifeResolutionStep?.let {
                appendLine("${indent}            carLifeResolutionStep = $it,")
            }
            appendLine("${indent}        ),")
            appendLine("${indent}    ),")
        }
        facts.vehicle?.let { status ->
            appendLine("${indent}    vehicle = HeadUnitFact.Override(")
            appendLine("${indent}        VehicleProfile(")
            appendLine("${indent}            type = VehicleType.${status.type},")
            appendLine("${indent}        ),")
            appendLine("${indent}    ),")
        }
        if (facts.capabilities.isNotEmpty()) {
            appendLine("${indent}    capabilities = setOf(")
            facts.capabilities.forEach { capability ->
                appendLine("${indent}        HeadUnitCapability.$capability,")
            }
            appendLine("${indent}    ),")
        }
        appendLine("${indent}),")
    }

    private fun String.kotlinString(): String =
        buildString {
            append('"')
            this@kotlinString.forEach { character ->
                when (character) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> append(character)
                }
            }
            append('"')
        }

    private fun String?.kotlinNullableString(): String =
        this?.kotlinString() ?: "null"
}

private sealed interface JsonValue {
    data class ObjectValue(val value: Map<String, JsonValue>) : JsonValue
    data class ArrayValue(val value: List<JsonValue>) : JsonValue
    data class StringValue(val value: String) : JsonValue
    data class NumberValue(val value: Int) : JsonValue
    data class BooleanValue(val value: Boolean) : JsonValue
    data object NullValue : JsonValue

    fun objectValue(path: String): Map<String, JsonValue> =
        (this as? ObjectValue)?.value
            ?: throw GradleException("$path must be an object")

    fun arrayValue(path: String): List<JsonValue> =
        (this as? ArrayValue)?.value
            ?: throw GradleException("$path must be an array")

    fun stringValue(path: String): String =
        (this as? StringValue)?.value
            ?: throw GradleException("$path must be a string")

    fun intValue(path: String): Int =
        (this as? NumberValue)?.value
            ?: throw GradleException("$path must be an integer")

    fun booleanValue(path: String): Boolean =
        (this as? BooleanValue)?.value
            ?: throw GradleException("$path must be a boolean")
}

private class JsonParser(private val source: String) {
    private var offset = 0

    fun parse(): JsonValue {
        val value = parseValue()
        skipWhitespace()
        if (offset != source.length) fail("Unexpected trailing content")
        return value
    }

    private fun parseValue(): JsonValue {
        skipWhitespace()
        if (offset >= source.length) fail("Unexpected end of input")
        return when (source[offset]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> JsonValue.StringValue(parseString())
            '-' -> JsonValue.NumberValue(parseInt())
            in '0'..'9' -> JsonValue.NumberValue(parseInt())
            't' -> parseLiteral("true", JsonValue.BooleanValue(true))
            'f' -> parseLiteral("false", JsonValue.BooleanValue(false))
            'n' -> parseLiteral("null", JsonValue.NullValue)
            else -> fail("Unexpected character ${source[offset]}")
        }
    }

    private fun parseObject(): JsonValue.ObjectValue {
        expect('{')
        skipWhitespace()
        val values = linkedMapOf<String, JsonValue>()
        if (consume('}')) return JsonValue.ObjectValue(values)
        while (true) {
            skipWhitespace()
            if (offset >= source.length || source[offset] != '"') {
                fail("Object key must be a string")
            }
            val key = parseString()
            if (key in values) fail("Duplicate object key $key")
            skipWhitespace()
            expect(':')
            values[key] = parseValue()
            skipWhitespace()
            if (consume('}')) break
            expect(',')
        }
        return JsonValue.ObjectValue(values)
    }

    private fun parseArray(): JsonValue.ArrayValue {
        expect('[')
        skipWhitespace()
        val values = mutableListOf<JsonValue>()
        if (consume(']')) return JsonValue.ArrayValue(values)
        while (true) {
            values += parseValue()
            skipWhitespace()
            if (consume(']')) break
            expect(',')
        }
        return JsonValue.ArrayValue(values)
    }

    private fun parseString(): String {
        expect('"')
        return buildString {
            while (offset < source.length) {
                when (val character = source[offset++]) {
                    '"' -> return@buildString
                    '\\' -> append(parseEscape())
                    in '\u0000'..'\u001f' -> fail("Control character in string")
                    else -> append(character)
                }
            }
            fail("Unterminated string")
        }
    }

    private fun parseEscape(): Char {
        if (offset >= source.length) fail("Unterminated escape")
        return when (val escaped = source[offset++]) {
            '"' -> '"'
            '\\' -> '\\'
            '/' -> '/'
            'b' -> '\b'
            'f' -> '\u000c'
            'n' -> '\n'
            'r' -> '\r'
            't' -> '\t'
            'u' -> {
                if (offset + 4 > source.length) fail("Incomplete unicode escape")
                val value = source.substring(offset, offset + 4)
                    .toIntOrNull(16)
                    ?: fail("Invalid unicode escape")
                offset += 4
                value.toChar()
            }
            else -> fail("Invalid escape $escaped")
        }
    }

    private fun parseInt(): Int {
        val start = offset
        if (source[offset] == '-') offset += 1
        if (offset >= source.length) fail("Incomplete number")
        if (source[offset] == '0') {
            offset += 1
        } else {
            if (source[offset] !in '1'..'9') fail("Invalid number")
            while (offset < source.length && source[offset].isDigit()) offset += 1
        }
        if (
            offset < source.length &&
            (source[offset] == '.' || source[offset] == 'e' || source[offset] == 'E')
        ) {
            fail("Only integer numbers are supported")
        }
        return source.substring(start, offset).toIntOrNull()
            ?: fail("Integer is out of range")
    }

    private fun <Value : JsonValue> parseLiteral(
        literal: String,
        value: Value,
    ): Value {
        if (!source.startsWith(literal, offset)) fail("Expected $literal")
        offset += literal.length
        return value
    }

    private fun skipWhitespace() {
        while (offset < source.length && source[offset].isWhitespace()) offset += 1
    }

    private fun expect(expected: Char) {
        skipWhitespace()
        if (!consume(expected)) fail("Expected $expected")
    }

    private fun consume(expected: Char): Boolean {
        if (offset < source.length && source[offset] == expected) {
            offset += 1
            return true
        }
        return false
    }

    private fun fail(message: String): Nothing =
        throw GradleException("$message at offset $offset")
}

package com.igilro.server.route.infrastructure.prediction

import com.igilro.server.route.domain.prediction.ModelScene
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.math.floor

internal class PredictionRegionFiles(private val folder: Path) {
    private val mapper=JsonMapper.builder().build()
    fun scene(id: String,longitude: Double=127.0374,schema: Int=2,west: Double=longitude-.0004,east: Double=longitude+.0006): Path {
        val directory=folder.resolve(id);Files.createDirectories(directory)
        val osm="""<osm version="0.6"><meta osm_base="2026-10-25T00:00:00Z"/>
            <node id="1" lon="$longitude" lat="37.5483"/><node id="2" lon="${longitude+.0002}" lat="37.5484"/>
            <way id="10"><nd ref="1"/><nd ref="2"/><tag k="highway" v="footway"/></way></osm>""".toByteArray()
        Files.write(directory.resolve("roads.osm"),osm)
        val size=36.0/(1 shl 15)
        val root=mapOf("schemaVersion" to schema,"scope" to "CONNECTED_REGION","kind" to "PUBLIC_3D_MODEL_PREDICTION_ONLY",
            "modelVersion" to ModelScene.MODEL_VERSION,"sceneComplete" to false,
            "graph" to mapOf("roadsFile" to "roads.osm","roadsSha256" to sha(osm),"areaId" to id,"areaName" to id,
                "bounds" to listOf(west,37.548,east,37.549)),
            "projection" to mapOf("origin" to listOf(longitude,37.5483),"coefficients" to listOf(listOf(88000.0,0.0),listOf(0.0,111000.0),listOf(0.0,0.0)),"checkedMaxErrorMeters" to .01,"targetCrs" to "EPSG:5179"),
            "terrain" to listOf(mapOf("level" to 15,"x" to floor((longitude+180)/size).toInt(),"y" to floor((37.5483+90)/size).toInt(),"values" to List(4225) { 10.0 })),
            "buildings" to listOf(mapOf("id" to "model-$id","heightSource" to "VWORLD_MODEL_ATTRIBUTE","baseMethod" to "DEM_AT_MODEL_INTERIOR_POINT",
                "sourceUrl" to "https://cdn.vworld.kr/TDServer/services/map4/fixture.b3dm","sourceSha256" to "a".repeat(64),"heightMeters" to 20.0,"baseElevationMeters" to 10.0,
                "polygons" to listOf(listOf(listOf(listOf(longitude+.0001,37.5482),listOf(longitude+.0002,37.5482),listOf(longitude+.0002,37.5483),listOf(longitude+.0001,37.5482)))))),
            "limitations" to listOf("MODEL_HEIGHTS_ARE_NOT_ACTUAL_HEIGHTS","PARTIAL_PROVIDER_SCENE"),"attribution" to "synthetic fixture",
            "omittedModelIds" to emptyList<String>(),"sceneBufferMetersApprox" to 150.0)
        return directory.resolve("scene.json").also { Files.write(it,mapper.writeValueAsBytes(root)) }
    }
    fun catalog(scenes: List<Path>,defaultId: String="alpha",entriesTransform: (List<Map<String,Any>>) -> List<Map<String,Any>> = { it }): Path {
        val entries=scenes.map { file ->
            val root=mapper.readTree(Files.readAllBytes(file));val graph=root["graph"]
            mapOf<String,Any>("areaId" to graph["areaId"].asString(),"name" to graph["areaName"].asString(),
                "bounds" to (0..3).map { graph["bounds"][it].asDouble() },"sceneFile" to folder.relativize(file).toString(),
                "sha256" to sha(Files.readAllBytes(file)))
        }
        return folder.resolve("regions.json").also { Files.write(it,mapper.writeValueAsBytes(mapOf("schemaVersion" to 1,
            "kind" to "PUBLIC_3D_MODEL_REGION_CATALOG","defaultRegionId" to defaultId,"regions" to entriesTransform(entries)))) }
    }
    private fun sha(bytes: ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

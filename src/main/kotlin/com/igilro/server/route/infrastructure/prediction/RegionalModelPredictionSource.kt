package com.igilro.server.route.infrastructure.prediction

import com.igilro.server.route.application.*
import com.igilro.server.route.domain.*
import com.igilro.server.route.domain.prediction.*
import com.igilro.server.route.domain.shade.*
import tools.jackson.core.StreamReadFeature
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/** Immutable catalog + bounded LRU. Nearby connected districts belong to one graph, never synthetic region joins. */
class RegionalModelPredictionSource(
    manifest: Path,
    private val maxCachedRegions: Int = 2,
    private val loader: (Path) -> FileModelPredictionSource = ::FileModelPredictionSource,
) : ModelPredictionSource, ModelMapSource {
    private data class Entry(val region: PredictionRegion,val file: Path,val sha256: String)
    private val entries: List<Entry>
    private val cache=LinkedHashMap<String,FileModelPredictionSource>(4,.75f,true)

    init {
        require(maxCachedRegions in 1..4)
        require(Files.isRegularFile(manifest) && Files.size(manifest) in 1..65_536)
        val root=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build().readTree(Files.readAllBytes(manifest))
        require(root["schemaVersion"]?.asInt()==1 && root["kind"]?.asString()=="PUBLIC_3D_MODEL_REGION_CATALOG")
        val directory=manifest.toRealPath().parent
        val defaultId=root["defaultRegionId"]?.asString()
        val regions=requireNotNull(root["regions"]); require(regions.isArray && regions.size() in 1..32)
        entries=(0 until regions.size()).map { index ->
            val r=regions[index]
            val id=requireNotNull(r["areaId"]?.asString()); require(id.matches(Regex("[a-z0-9][a-z0-9-]{0,63}")))
            val name=requireNotNull(r["name"]?.asString()); require(name.isNotBlank() && name.length<=100 && name.none(Char::isISOControl))
            val values=requireNotNull(r["bounds"]); require(values.isArray && values.size()==4)
            val b=(0..3).map { require(values[it].isNumber); values[it].asDouble() }
            val bounds=Bounds(b[0],b[1],b[2],b[3])
            require(b[0]>=124 && b[2]<=132 && b[1]>=33 && b[3]<=39 && b[2]-b[0]<=.05 && b[3]-b[1]<=.05)
            val relative=Path.of(requireNotNull(r["sceneFile"]?.asString()))
            require(!relative.isAbsolute && relative.none { it.toString()==".." })
            val file=directory.resolve(relative).normalize().toRealPath()
            require(file.startsWith(directory) && Files.isRegularFile(file) && Files.size(file) in 1..96_000_000)
            val sha=requireNotNull(r["sha256"]?.asString()); require(sha.matches(Regex("[a-f0-9]{64}")))
            require(digest(file)==sha) { "Region scene checksum mismatch" }
            Entry(PredictionRegion(id,name,bounds,"model-scene-v2-$sha",id==defaultId),file,sha)
        }
        require(entries.map { it.region.areaId }.toSet().size==entries.size)
        require(entries.map { it.file }.toSet().size==entries.size)
        require(entries.map { it.sha256 }.toSet().size==entries.size)
        require(entries.count { it.region.defaultRegion }==1)
    }

    override fun regions()=entries.map { it.region }
    override fun current()=load(entries.single { it.region.defaultRegion }).current()
    override fun resolve(points: List<Coordinate>,areaId: String?): PredictionSceneInfo {
        val entry=if(areaId!=null) entries.find { it.region.areaId==areaId }
            ?: throw RouteFailure(RouteFailureReason.PREDICTION_REGION_NOT_FOUND)
        else {
            val candidates=entries.filter { entry -> points.all(entry.region.bounds::contains) }
            candidates.find { it.region.defaultRegion } ?: candidates.minWithOrNull(compareBy<Entry> {
                val b=it.region.bounds; (b.east-b.west)*(b.north-b.south)
            }.thenBy { it.region.areaId }) ?: throw RouteFailure(RouteFailureReason.OUTSIDE_SUPPORTED_AREA)
        }
        if(points.any { !entry.region.bounds.contains(it) }) throw RouteFailure(RouteFailureReason.OUTSIDE_SUPPORTED_AREA)
        return requireNotNull(load(entry).current())
    }
    override fun measure(info: PredictionSceneInfo,paths: List<List<Coordinate>>,center: Coordinate,sun: SolarPosition)=
        source(info).measure(info,paths,center,sun)
    override fun trace(info: PredictionSceneInfo,path: List<Coordinate>,center: Coordinate,sun: SolarPosition)=
        source(info).trace(info,path,center,sun)
    override fun map(info: PredictionSceneInfo,grid: MapGrid,center: Coordinate,sun: SolarPosition)=
        source(info).map(info,grid,center,sun)

    private fun source(info: PredictionSceneInfo)=load(entries.find { it.region.predictionDataVersion==info.dataVersion && it.region.areaId==info.graph.areaId }
        ?: throw RouteFailure(RouteFailureReason.PREDICTION_VERSION_MISMATCH))

    @Synchronized
    private fun load(entry: Entry): FileModelPredictionSource {
        cache[entry.region.areaId]?.let { return it }
        val source=try {
            require(digest(entry.file)==entry.sha256) { "Region changed after catalog validation" }
            loader(entry.file).also { source ->
                val info=requireNotNull(source.current())
                require(info.dataVersion==entry.region.predictionDataVersion && info.graph.areaId==entry.region.areaId &&
                    info.graph.bounds==entry.region.bounds && info.areaName==entry.region.name) { "Region metadata mismatch" }
            }
        } catch (error: Exception) { throw RouteFailure(RouteFailureReason.PREDICTION_DATA_UNAVAILABLE,error) }
        cache[entry.region.areaId]=source
        while(cache.size>maxCachedRegions) cache.remove(cache.keys.first())
        return source
    }

    private fun digest(file: Path): String {
        val hash=MessageDigest.getInstance("SHA-256")
        Files.newInputStream(file).use { stream ->
            val buffer=ByteArray(65_536)
            while(true) { val count=stream.read(buffer); if(count<0) break; hash.update(buffer,0,count) }
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }
}

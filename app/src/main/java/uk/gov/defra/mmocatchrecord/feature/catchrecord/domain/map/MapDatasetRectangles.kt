package uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.map

import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.StatisticalSubRectangle
import uk.gov.defra.mmocatchrecord.mapdata.MapDataset
import uk.gov.defra.mmocatchrecord.mapdata.SerializableSubRectangle

/** Every selectable (sea-overlapping) sub-rectangle in the offline [MapDataset] — the map's own pick list. */
fun MapDataset.selectableStatisticalSubRectangles(): List<StatisticalSubRectangle> =
    subRectangles.filter { it.isSeaOverlapping }.map { it.toStatisticalSubRectangle() }

// The id is the reference-data row id (GeoJSON OBJECTID) the backend requires; no statisticalAreaId grouping.
fun SerializableSubRectangle.toStatisticalSubRectangle(): StatisticalSubRectangle =
    StatisticalSubRectangle(
        id = objectId.toString(),
        code = code,
        statisticalAreaId = "",
        centroidLatitude = centroid.lat,
        centroidLongitude = centroid.lon,
        icesRectangleName = icesName.takeIf { it.isNotBlank() },
    )

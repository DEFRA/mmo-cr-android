package uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.map

import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.StatisticalSubRectangle
import uk.gov.defra.mmocatchrecord.mapdata.MapDataset
import uk.gov.defra.mmocatchrecord.mapdata.SerializableSubRectangle

/** Every selectable (sea-overlapping) sub-rectangle in the offline [MapDataset] — the map's own pick list. */
fun MapDataset.selectableStatisticalSubRectangles(): List<StatisticalSubRectangle> =
    subRectangles.filter { it.isSeaOverlapping }.map { it.toStatisticalSubRectangle() }

// The dataset has no reference-data row id or statisticalAreaId grouping, so the code doubles as the id.
fun SerializableSubRectangle.toStatisticalSubRectangle(): StatisticalSubRectangle =
    StatisticalSubRectangle(
        id = code,
        code = code,
        statisticalAreaId = "",
        centroidLatitude = centroid.lat,
        centroidLongitude = centroid.lon,
        icesRectangleName = icesName.takeIf { it.isNotBlank() },
    )

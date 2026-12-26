package com.airdix.crowdcounter.ml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * YoloPostProcessor 纯 JVM 单元测试（含 v0.2.0 遮挡行人回归测试与多目标解码测试）。
 */
class YoloPostProcessorTest {

    @Test
    fun standardModeKeepsOccludedPeople() {
        // 前排大框与后排被遮挡半身框：IoU < 0.50，但 IoMin > 0.78
        val front = PersonBox(id = 1, x1 = 100f, y1 = 100f, x2 = 260f, y2 = 500f, score = 0.92f, classId = 0, sourceTile = 0)
        val backOccluded = PersonBox(id = 2, x1 = 130f, y1 = 130f, x2 = 230f, y2 = 340f, score = 0.65f, classId = 0, sourceTile = 0)

        // 标准模式（同一切片 sourceTile=0，关闭跨切片 IoMin）必须同时保留 2 人！
        val kept = YoloPostProcessor.nms(listOf(front, backOccluded), enableCrossTileIoMin = false)
        assertEquals(2, kept.size)
    }

    @Test
    fun denseSliceSuppressesCrossTileHalfBodyDuplicateOnly() {
        val fullBody = PersonBox(id = 1, x1 = 100f, y1 = 100f, x2 = 260f, y2 = 500f, score = 0.92f, classId = 0, sourceTile = 0)
        val crossTileDup = PersonBox(id = 2, x1 = 130f, y1 = 120f, x2 = 230f, y2 = 340f, score = 0.72f, classId = 0, sourceTile = 1)
        val sameTilePerson = PersonBox(id = 3, x1 = 130f, y1 = 120f, x2 = 230f, y2 = 340f, score = 0.70f, classId = 0, sourceTile = 0)

        val keptCross = YoloPostProcessor.nms(listOf(fullBody, crossTileDup), enableCrossTileIoMin = true)
        assertEquals(1, keptCross.size)
        assertEquals(1, keptCross[0].id)

        val keptSame = YoloPostProcessor.nms(listOf(fullBody, sameTilePerson), enableCrossTileIoMin = true)
        assertEquals(2, keptSame.size)
    }

    @Test
    fun decodePoultryAndVehicleTargets() {
        val numBoxes = 2
        val output = FloatArray(84 * numBoxes)
        // anchor 0: bird (class 14)
        output[0] = 200f; output[numBoxes] = 200f; output[numBoxes * 2] = 60f; output[numBoxes * 3] = 50f
        output[(4 + 14) * numBoxes] = 0.88f
        // anchor 1: car (class 2)
        output[1] = 420f; output[numBoxes + 1] = 300f; output[numBoxes * 2 + 1] = 140f; output[numBoxes * 3 + 1] = 90f
        output[(4 + 2) * numBoxes + 1] = 0.84f

        val meta = LetterboxMeta(scale = 1f, padX = 0, padY = 0, regionW = 640f, regionH = 640f)
        var id = 1
        val birds = YoloPostProcessor.decodeBoxes(output, numBoxes, meta, CountTarget.POULTRY, 0.2f) { id++ }
        assertEquals(1, birds.size)
        assertEquals(14, birds[0].classId)

        val cars = YoloPostProcessor.decodeBoxes(output, numBoxes, meta, CountTarget.VEHICLES, 0.2f) { id++ }
        assertEquals(1, cars.size)
        assertEquals(2, cars[0].classId)

        val all = YoloPostProcessor.decodeBoxes(output, numBoxes, meta, CountTarget.ALL_OBJECTS, 0.2f) { id++ }
        assertEquals(2, all.size)
        assertTrue(all.map { it.classId }.containsAll(listOf(14, 2)))
    }

    @Test
    fun denseTilesCoverFullFrame() {
        val tiles = YoloPostProcessor.buildDenseTiles(1080, 1440, gridN = 2, overlap = 0.20f)
        assertEquals(4, tiles.size)
        assertEquals(0, tiles.first().x)
        assertEquals(0, tiles.first().y)
        val last = tiles.last()
        assertEquals(1080, last.x + last.w)
        assertEquals(1440, last.y + last.h)
    }

    @Test
    fun ultra4x4TilesCoverFullFrame() {
        val tiles = YoloPostProcessor.buildDenseTiles(1684, 1208, gridN = 4, overlap = 0.20f)
        assertEquals(16, tiles.size)
        assertEquals(0, tiles.first().x)
        assertEquals(0, tiles.first().y)
        val last = tiles.last()
        assertTrue(last.x + last.w >= 1680)
        assertTrue(last.y + last.h >= 1204)
    }
}

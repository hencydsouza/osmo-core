package dev.osmo.app

import dev.osmo.app.data.Cue
import dev.osmo.app.data.chime
import dev.osmo.app.data.CueTracker
import dev.osmo.app.data.Sounds
import org.junit.Assert.assertEquals
import org.junit.Test

class CueTrackerTest {
    private val s = Sounds(startStop = true, tickSeconds = 30)

    @Test
    fun startTickStop() {
        val t = CueTracker()
        assertEquals(null, t.next(false, 0, s))
        assertEquals(Cue.START, t.next(true, 0, s))
        assertEquals(null, t.next(true, 29, s))
        assertEquals(Cue.TICK, t.next(true, 30, s))
        assertEquals(null, t.next(true, 31, s))
        assertEquals(Cue.STOP, t.next(false, 0, s))
        assertEquals(null, t.next(false, 0, s))
    }

    @Test
    fun joiningARecordingIsNotAStartAndOffMeansOff() {
        val t = CueTracker()
        assertEquals(null, t.next(true, 95, s))
        assertEquals(null, t.next(true, 96, s))
        assertEquals(Cue.TICK, t.next(true, 120, s))
        val off = Sounds(startStop = false, tickSeconds = 0)
        assertEquals(null, t.next(false, 0, off))
        assertEquals(null, t.next(true, 60, off))
    }

    @Test fun chimesAreShortAudibleAndUnclipped() {
        for (cue in Cue.entries) {
            val s = chime(cue)
            val peak = s.maxOf { kotlin.math.abs(it.toInt()) }
            assert(s.size < 44100 && peak in 3000..32000) { "$cue ${s.size} $peak" }
        }
    }
}

import com.roadpulse.app.DeadReckoner
import kotlin.math.*
import java.util.Random

// Simulated drive: 40 s east at 15 m/s with GPS, then a 25 s GPS outage (straight 8 s, LEFT turn 90 deg in 5 s, straight 12 s).
// The gyro has bias and noise, and the phone is mounted tilted (gravity not on one axis), to prove the mounting does not matter.
class DeadReckonerTest {
@org.junit.Test fun simulatedTunnel() {
    val rnd = Random(5)
    val lat0 = 19.0; val lon0 = 72.8
    var x = 0.0; var y = 0.0; var hd = PI / 2            // east, clockwise from north
    val v = 15.0
    var okAll = true
    for (trial in 1..3) {
        val dr = DeadReckoner()
        x = 0.0; y = 0.0; hd = PI / 2
        val biasDegS = listOf(0.0, 0.5, -0.8)[trial - 1]
        // tilted phone: "up" in device axes
        val tilt = Math.toRadians(35.0)
        val gx = (9.81 * sin(tilt)).toFloat(); val gy = 0f; val gz = (9.81 * cos(tilt)).toFloat()
        val gn = 9.81
        var t = 0L; val T0 = 1_796_000_000_000L
        var lastEmit: com.roadpulse.app.DrFix? = null
        var emitted = 0
        var maxErr = 0.0; var errAt10 = 0.0; var errAt25 = 0.0; var accAt25 = 0f
        var coverBad = 0
        while (t <= 65_000) {
            val s = t / 1000.0
            // truth: yaw rate in rad/s (positive = counter-clockwise = left)
            var yawUp = 0.0
            if (s in 48.0..53.0) yawUp = Math.toRadians(90.0 / 5.0)    // left turn between 48 s and 53 s (outage is 40..65 s)
            hd -= yawUp * 0.02
            x += v * sin(hd) * 0.02; y += v * cos(hd) * 0.02
            // gyro in device axes: yaw rate acts along the 'up' axis (gx,gy,gz)/g
            val w = yawUp + Math.toRadians(biasDegS) + rnd.nextGaussian() * 0.01
            val wx = (w * gx / gn).toFloat(); val wy = (w * gy / gn).toFloat(); val wz = (w * gz / gn).toFloat()
            dr.onGyro(T0 + t, wx, wy, wz, gx, gy, gz)
            if (t % 1000L == 0L) {
                val lat = lat0 + y / 111_320.0; val lon = lon0 + x / (111_320.0 * cos(Math.toRadians(lat0)))
                if (s < 40.0) {
                    // real GPS with 4 m noise; bearing only given as speed>2 -> use truth bearing
                    val nl = lat + rnd.nextGaussian() * 3.0 / 111_320.0; val no = lon + rnd.nextGaussian() * 3.0 / 111_320.0
                    dr.onFix(T0 + t, nl, no, v.toFloat(), Math.toDegrees((hd + 2 * PI) % (2 * PI)).toFloat(), 5f)
                } else {
                    val e = dr.tick(T0 + t)
                    if (e != null) {
                        emitted++
                        val err = DeadReckoner.distanceM(lat, lon, e.lat, e.lon)
                        maxErr = max(maxErr, err)
                        if (s.toInt() == 50) errAt10 = err
                        if (s.toInt() == 64) { errAt25 = err; accAt25 = e.accM }
                        if (err > e.accM) coverBad++
                        lastEmit = e
                    }
                }
            }
            t += 20
        }
        println("trial $trial bias ${biasDegS} deg/s: emitted $emitted fixes | error at 10 s ${"%.1f".format(errAt10)} m | at 24 s ${"%.1f".format(errAt25)} m (reported accuracy ${"%.0f".format(accAt25)} m) | max ${"%.1f".format(maxErr)} m | error above reported accuracy: $coverBad")
        if (emitted < 20 || coverBad > 0 || errAt25 > 60) okAll = false
    }
    // a stationary vehicle must not produce phantom movement
    val d2 = DeadReckoner()
    d2.onFix(1000L, 19.0, 72.8, 0f, null, 5f); d2.onFix(2000L, 19.0, 72.8, 0.2f, null, 5f)
    var ph = 0; for (s in 3..20) if (d2.tick(2000L + s * 1000L) != null) ph++
    println("stationary: phantom fixes = $ph"); if (ph != 0) okAll = false
    // while GPS is healthy nothing is emitted
    val d3 = DeadReckoner(); d3.onFix(0L, 19.0, 72.8, 10f, 90f, 5f)
    var em = 0; for (s in 1..2) if (d3.tick(s * 1000L) != null) em++
    println("healthy GPS: emitted = $em"); if (em != 0) okAll = false
    // stops after 30 s
    val d4 = DeadReckoner(); d4.onFix(0L, 19.0, 72.8, 10f, 90f, 5f)
    var last = -1; for (s in 1..45) if (d4.tick(s * 1000L) != null) last = s
    println("last estimate at ${last} s after the last fix"); if (last != 30) okAll = false
    println(if (okAll) "DR TEST OK" else "DR TEST FAILED")
    check(okAll)
}

}

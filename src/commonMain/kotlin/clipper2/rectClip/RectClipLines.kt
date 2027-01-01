package clipper2.rectClip

import Clipper
import clipper2.core.JsClassExport
import clipper2.core.Path64
import clipper2.core.Paths64
import clipper2.core.Rect64
import clipper2.rectClip.Location.INSIDE

/**
 * RectClipLines intersects subject open paths (polylines) with the specified
 * rectangular clipping region.
 *
 *
 * This function is extremely fast when compared to the Library's general
 * purpose Intersect clipper. Where Intersect has roughly O(n³) performance,
 * RectClipLines has O(n) performance.
 *
 * @since 1.0.6
 */
@JsClassExport
class RectClipLines(rect: Rect64?) : RectClip(rect!!) {
    /** Clips open paths. [convexOnly] has no effect. */
    override fun execute(paths: Paths64, convexOnly: Boolean): Paths64 {
        val solution = Paths64()
        if (rect.isEmpty()) return solution
        for (path in paths) {
            if (path.size < 2 || !rect.intersects(Clipper.getBounds(path))) continue
            clip(path)
            for (last in results) {
                if (last == null || last === last.next) continue
                val line = Path64()
                var op = last.next // the beginning of the line
                do {
                    line.add(op.pt.clone())
                    op = op.next
                } while (op !== last.next)
                solution.add(line)
            }
            results.clear()
        }
        return solution
    }

    private fun clip(path: Path64) {
        val highI = path.lastIndex
        location = getLocation(rect, path[0])
        if (isOn(path[0])) {
            val i = (1..highI).firstOrNull { !isOn(path[it]) }
            if (i == null) {
                // all of the path must be inside the rectangle
                for (pt in path) add(pt)
                return
            }
            if (getLocation(rect, path[i]) == INSIDE) location = INSIDE
        }
        if (location == INSIDE) add(path[0])

        nextIndex = 1
        while (nextIndex <= highI) {
            val prev = location
            getNextLocation(path)
            if (nextIndex > highI) break
            val pt = path[nextIndex]
            val prevPt = path[nextIndex - 1]
            if (!getIntersection(pt, prevPt, location)) {
                // ie remaining outside
                nextIndex++
                continue
            }

            // we must be crossing the rectangle's boundary to get here
            val ip = intersection
            if (location == INSIDE) { // path must be entering the rectangle
                add(ip, true)
            } else if (prev != INSIDE) {
                // Passing right through the rectangle. 'ip' here will be the second intersection, but we also need the
                // first.
                getIntersection(prevPt, pt, prev)
                add(intersection, true)
                add(ip)
            } else { // path must be exiting the rectangle
                add(ip)
            }
        }
    }
}

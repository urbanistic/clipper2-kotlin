package clipper2.engine

import clipper2.core.JsClassExport

@JsClassExport
enum class PointInPolygonResult {
    IsOn,
    IsInside,
    IsOutside
}

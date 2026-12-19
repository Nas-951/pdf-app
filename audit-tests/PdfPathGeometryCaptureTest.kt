import com.example.pdfapp.audit.PdfPathGeometryCapture as Capture

fun main() {
    run {
        val c=Capture(0); c.moveTo(1.0,1.0); c.concat(Capture.Matrix(e=10.0)); c.lineTo(2.0,2.0); c.paint(Capture.Paint.STROKE)
        val p=c.results().single(); check((p.segments[1] as Capture.Segment.Line).to == Capture.Point(12.0,2.0))
    }
    run {
        val c=Capture(0); c.moveTo(0.0,0.0); c.save(); c.concat(Capture.Matrix(e=20.0)); c.lineTo(1.0,0.0); c.restore(); c.lineTo(2.0,0.0); c.paint(Capture.Paint.STROKE)
        val s=c.results().single().segments; check((s[1] as Capture.Segment.Line).to.x==21.0); check((s[2] as Capture.Segment.Line).to.x==2.0)
    }
    run {
        val c=Capture(0); c.rectangle(0.0,0.0,10.0,10.0); c.clip(true); c.paint(Capture.Paint.END_PATH)
        c.rectangle(1.0,1.0,2.0,2.0); c.paint(Capture.Paint.FILL_NONZERO)
        check(c.results().single().clip.single().evenOdd)
    }
    run {
        val c=Capture(0); c.moveTo(0.0,0.0); c.lineTo(1.0,0.0); c.paint(Capture.Paint.FILL_EVENODD)
        check(c.results().single().evenOdd)
    }
    run {
        val c=Capture(0); c.markUnsupported("BI"); check(!c.isComplete()); check(c.incompleteReasons().isNotEmpty())
    }
    run {
        val c=Capture(0); c.moveTo(2.0,3.0); c.lineTo(5.0,3.0); c.closePath(); c.lineTo(2.0,8.0); c.paint(Capture.Paint.STROKE)
        check((c.results().single().segments.last() as Capture.Segment.Line).to == Capture.Point(2.0,8.0))
    }
    run {
        val c=Capture(0); c.moveTo(0.0,0.0); c.lineTo(1.0,0.0); c.markUnsupported("XX"); c.paint(Capture.Paint.STROKE)
        val p=c.results().single(); check(!p.complete); check("Unsupported operator: XX" in p.reasons)
    }
    run {
        val c=Capture(0); c.moveTo(0.0,0.0); c.lineTo(1.0,0.0); c.paint(Capture.Paint.STROKE)
        c.markUnsupported("XX"); check(c.results().single().complete); check(!c.isComplete())
    }
    run {
        val c=Capture(0); c.setStrokeStyle(Capture.StrokeStyle(dashPhase=Double.POSITIVE_INFINITY)); check(!c.isComplete())
    }
    run {
        val c=Capture(0); c.moveTo(1.0,2.0); c.curveV(3.0,4.0,5.0,6.0); c.paint(Capture.Paint.STROKE)
        val curve=c.results().single().segments[1] as Capture.Segment.Cubic
        check(curve.c1 == Capture.Point(1.0,2.0)); check(curve.c2 == Capture.Point(3.0,4.0)); check(curve.to == Capture.Point(5.0,6.0))
    }
    run {
        val c=Capture(0); c.moveTo(1.0,2.0); c.curveY(3.0,4.0,5.0,6.0); c.paint(Capture.Paint.STROKE)
        val curve=c.results().single().segments[1] as Capture.Segment.Cubic
        check(curve.c1 == Capture.Point(3.0,4.0)); check(curve.c2 == Capture.Point(5.0,6.0)); check(curve.to == Capture.Point(5.0,6.0))
    }
    run {
        val c=Capture(0)
        c.moveTo(1.0,1.0); c.lineTo(4.0,1.0)
        val parent=c.suspendCurrentPath()
        c.moveTo(20.0,20.0); c.lineTo(25.0,20.0); c.paint(Capture.Paint.STROKE)
        c.restoreCurrentPath(parent)
        c.lineTo(4.0,5.0); c.paint(Capture.Paint.STROKE)
        val paths=c.results()
        check(paths.size==2)
        check(paths[0].segments.first()==Capture.Segment.Move(Capture.Point(20.0,20.0)))
        check(paths[1].segments.first()==Capture.Segment.Move(Capture.Point(1.0,1.0)))
        check((paths[1].segments.last() as Capture.Segment.Line).to==Capture.Point(4.0,5.0))
    }
    run {
        val c=Capture(0)
        c.setSourceStreamId("P0/FORM_A@7")
        c.setOccurrencePath(listOf("P0:FORM_A@7"))
        c.setCurrentOperatorIndex(3)
        c.moveTo(1.0,1.0)
        c.setCurrentOperatorIndex(4)
        c.lineTo(5.0,1.0)
        c.setCurrentOperatorIndex(5)
        c.paint(Capture.Paint.STROKE)
        val p=c.results().single()
        check(p.sourceStreamId == "P0/FORM_A@7")
        check(p.occurrencePath == listOf("P0:FORM_A@7"))
        check(p.pathStartOperatorIndex == 3L)
        check(p.paintOperatorIndex == 5L)
    }
    println("13 PdfPathGeometryCapture tests: PASS")

}

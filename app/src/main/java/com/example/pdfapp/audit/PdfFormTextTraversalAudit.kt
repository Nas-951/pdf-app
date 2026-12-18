package com.example.pdfapp.audit

/**
 * PDFBox-independent bounded traversal core for text-bearing page/Form scopes.
 * A PDFBox adapter must supply one record per decoded page/Form content stream and
 * one invocation per Do operator resolving to a Form XObject. This core validates
 * graph reachability, recursion, per-invocation matrices and aggregate budgets.
 * It does not parse PDF streams, render text, edit documents or authorize reconstruction.
 */
object PdfFormTextTraversalAudit {
    enum class ScopeKind { PAGE, FORM }
    enum class StreamStatus { COMPLETE, INCOMPLETE, FAILED }
    enum class Status { COMPLETE, INCOMPLETE, FAILED }

    /** PDF affine matrix in a,b,c,d,e,f order. */
    data class Matrix(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double) {
        fun values(): List<Double> = listOf(a, b, c, d, e, f)

        /** Composition in PDF column-vector convention: this * child. */
        fun compose(child: Matrix): Matrix = Matrix(
            a * child.a + c * child.b,
            b * child.a + d * child.b,
            a * child.c + c * child.d,
            b * child.c + d * child.d,
            a * child.e + c * child.f + e,
            b * child.e + d * child.f + f
        )

        companion object { val IDENTITY = Matrix(1.0, 0.0, 0.0, 1.0, 0.0, 0.0) }
    }

    data class Invocation(
        val resourceName: String,
        val targetScopeId: String,
        val matrix: Matrix
    )

    data class Scope(
        val id: String,
        val kind: ScopeKind,
        val streamStatus: StreamStatus,
        val invocations: List<Invocation>
    )

    data class Limits(
        val maxScopes: Int = 20_000,
        val maxInvocations: Int = 100_000,
        val maxDepth: Int = 64,
        val maxIdentifierCharacters: Int = 256,
        val maxMatrixMagnitude: Double = 1.0e12,
        val maxComposedMatrixMagnitude: Double = 1.0e15,
        val maxReasons: Int = 32
    )

    data class Visit(
        val scopeId: String,
        val kind: ScopeKind,
        val depth: Int,
        val invocationPath: List<String>,
        val effectiveMatrix: Matrix
    )

    data class Result(
        val status: Status,
        val scopesVisited: Int,
        val invocationsVisited: Int,
        val maximumDepth: Int,
        val visits: List<Visit>,
        val reasons: List<String>
    ) {
        val reconstructionAuthorized: Boolean get() = false
    }

    fun audit(rootScopeIds: List<String>, scopes: List<Scope>, limits: Limits = Limits()): Result {
        val reasons = ArrayList<String>()
        var status = Status.COMPLETE
        var invocationsVisited = 0
        var maximumDepth = 0
        val visits = ArrayList<Visit>()
        fun mark(code: String, failed: Boolean = false) {
            if (failed) status = Status.FAILED
            else if (status == Status.COMPLETE) status = Status.INCOMPLETE
            if (reasons.size < limits.maxReasons && code !in reasons) reasons += code
        }
        fun result(): Result = Result(status, if (status == Status.COMPLETE) visits.size else 0,
            if (status == Status.COMPLETE) invocationsVisited else 0,
            if (status == Status.COMPLETE) maximumDepth else 0,
            if (status == Status.COMPLETE) visits.toList() else emptyList(), reasons.toList())

        if (limits.maxScopes <= 0 || limits.maxInvocations <= 0 || limits.maxDepth < 0 ||
            limits.maxIdentifierCharacters <= 0 || !limits.maxMatrixMagnitude.isFinite() || limits.maxMatrixMagnitude <= 0.0 ||
            !limits.maxComposedMatrixMagnitude.isFinite() || limits.maxComposedMatrixMagnitude <= 0.0 || limits.maxReasons < 0) {
            mark("INVALID_LIMITS", true)
            return result()
        }
        if (rootScopeIds.isEmpty()) {
            mark("ROOT_SCOPE_MISSING")
            return result()
        }
        if (scopes.size > limits.maxScopes || rootScopeIds.size > limits.maxScopes) {
            mark("SCOPE_LIMIT")
            return result()
        }

        val byId = LinkedHashMap<String, Scope>()
        for (scope in scopes) {
            if (scope.id.isBlank() || scope.id.length > limits.maxIdentifierCharacters) {
                mark("INVALID_SCOPE_ID"); continue
            }
            if (byId.put(scope.id, scope) != null) mark("DUPLICATE_SCOPE_ID")
            if (scope.invocations.size > limits.maxInvocations) mark("INVOCATION_LIMIT")
            for (call in scope.invocations) {
                if (call.resourceName.isBlank() || call.resourceName.length > limits.maxIdentifierCharacters ||
                    call.targetScopeId.isBlank() || call.targetScopeId.length > limits.maxIdentifierCharacters) {
                    mark("INVALID_INVOCATION_REFERENCE")
                }
                if (call.matrix.values().any { !it.isFinite() || kotlin.math.abs(it) > limits.maxMatrixMagnitude }) {
                    mark("INVALID_FORM_MATRIX")
                }
            }
        }
        if (status != Status.COMPLETE) return result()

        data class Frame(val id: String, val depth: Int, val matrix: Matrix, val path: List<String>, val exit: Boolean = false)
        val active = HashSet<String>()
        val stack = java.util.ArrayDeque<Frame>()
        for (i in rootScopeIds.indices.reversed()) stack.addLast(Frame(rootScopeIds[i], 0, Matrix.IDENTITY, emptyList()))

        while (stack.isNotEmpty()) {
            val frame = stack.removeLast()
            if (frame.exit) { active.remove(frame.id); continue }
            if (frame.depth > limits.maxDepth) { mark("FORM_DEPTH_LIMIT"); continue }
            val scope = byId[frame.id]
            if (scope == null) { mark("FORM_SCOPE_UNRESOLVED"); continue }
            if (frame.id in active) { mark("FORM_RECURSION_CYCLE"); continue }
            if (scope.kind == ScopeKind.FORM && frame.depth == 0) { mark("FORM_USED_AS_ROOT"); continue }
            if (scope.streamStatus != StreamStatus.COMPLETE) {
                mark(if (scope.streamStatus == StreamStatus.FAILED) "FORM_STREAM_FAILED" else "FORM_STREAM_INCOMPLETE",
                    scope.streamStatus == StreamStatus.FAILED)
                continue
            }
            val effectiveValues = frame.matrix.values()
            if (effectiveValues.any { !it.isFinite() || kotlin.math.abs(it) > limits.maxComposedMatrixMagnitude }) {
                mark("COMPOSED_MATRIX_LIMIT"); continue
            }
            visits += Visit(scope.id, scope.kind, frame.depth, frame.path, frame.matrix)
            maximumDepth = maxOf(maximumDepth, frame.depth)
            active += frame.id
            stack.addLast(Frame(frame.id, frame.depth, frame.matrix, frame.path, true))
            for (index in scope.invocations.indices.reversed()) {
                val call = scope.invocations[index]
                invocationsVisited++
                if (invocationsVisited > limits.maxInvocations) { mark("INVOCATION_LIMIT"); break }
                val composed = frame.matrix.compose(call.matrix)
                if (composed.values().any { !it.isFinite() || kotlin.math.abs(it) > limits.maxComposedMatrixMagnitude }) {
                    mark("COMPOSED_MATRIX_LIMIT"); continue
                }
                val target = byId[call.targetScopeId]
                if (target == null) { mark("FORM_SCOPE_UNRESOLVED"); continue }
                if (target.kind != ScopeKind.FORM) { mark("XOBJECT_TARGET_NOT_FORM"); continue }
                val nextPath = frame.path + call.resourceName
                if (nextPath.size > limits.maxDepth + 1) { mark("FORM_DEPTH_LIMIT"); continue }
                stack.addLast(Frame(target.id, frame.depth + 1, composed, nextPath))
            }
            if (invocationsVisited > limits.maxInvocations) break
        }
        return result()
    }
}

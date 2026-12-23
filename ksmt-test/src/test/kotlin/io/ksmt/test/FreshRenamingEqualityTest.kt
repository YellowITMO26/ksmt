package io.ksmt.test

import io.ksmt.KContext
import kotlin.test.Test
import kotlin.test.assertFailsWith

class FreshRenamingEqualityTest {

    @Test
    fun expressionsDifferingInFreshNamesAreEqual(): Unit = with(KContext()) {
        val x = mkFreshConst("x", intSort)
        val y = mkFreshConst("y", intSort)
        val renamedX = mkFreshConst("x!fresh!7", intSort)
        val renamedY = mkFreshConst("y!fresh!8", intSort)

        assertEqualUpToFreshRenaming(
            expected = listOf(mkEqNoSimplify(x, y), mkArithLtNoSimplify(x, mkIntNum(2))),
            actual = listOf(mkEqNoSimplify(renamedX, renamedY), mkArithLtNoSimplify(renamedX, mkIntNum(2))),
        )
    }

    @Test
    fun swappedFreshDeclarationsAreNotEqual(): Unit = with(KContext()) {
        val x = mkFreshConst("x", intSort)
        val y = mkFreshConst("y", intSort)
        val renamedX = mkFreshConst("x!fresh!7", intSort)
        val renamedY = mkFreshConst("y!fresh!8", intSort)

        assertFailsWith<AssertionError> {
            assertEqualUpToFreshRenaming(
                expected = listOf(mkEqNoSimplify(x, y), mkArithLtNoSimplify(x, mkIntNum(2))),
                actual = listOf(mkEqNoSimplify(renamedX, renamedY), mkArithLtNoSimplify(renamedY, mkIntNum(2))),
            )
        }
    }
}

package com.aurora.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafScanBudgetTest {
    @Test fun enforcesDocumentBudgetAcrossTheWholeTraversal() {
        val budget = SafScanBudget(maxDocuments = 3, maxDirectories = 10, maxDepth = 4)
        assertTrue(budget.visitDocument())
        assertTrue(budget.visitDocument())
        assertTrue(budget.visitDocument())
        assertFalse(budget.visitDocument())
    }

    @Test fun enforcesDirectoryAndDepthBudgets() {
        val budget = SafScanBudget(maxDocuments = 100, maxDirectories = 2, maxDepth = 1)
        assertTrue(budget.enterDirectory(0))
        assertTrue(budget.enterDirectory(1))
        assertFalse(budget.enterDirectory(2))
        assertFalse(budget.enterDirectory(1))
    }

    @Test fun rejectsInvalidBudgetConfiguration() {
        runCatching { SafScanBudget(0, 1, 1) }.onSuccess { throw AssertionError("Expected invalid document budget") }
        runCatching { SafScanBudget(1, 0, 1) }.onSuccess { throw AssertionError("Expected invalid directory budget") }
        runCatching { SafScanBudget(1, 1, -1) }.onSuccess { throw AssertionError("Expected invalid depth") }
    }
}

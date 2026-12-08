package com.openfinance360.security

import com.openfinance360.workspace.Role
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class PermissionRulesTest {
    @Test
    fun `admin writes everything`() {
        assertEquals(Access.WRITE, PermissionRules.effective(Role.ADMIN, isOwner = false, granted = null))
    }

    @Test
    fun `user writes own accounts and granted ones`() {
        assertEquals(Access.WRITE, PermissionRules.effective(Role.USER, isOwner = true, granted = null))
        assertEquals(Access.WRITE, PermissionRules.effective(Role.USER, isOwner = false, granted = Access.WRITE))
        assertEquals(Access.READ, PermissionRules.effective(Role.USER, isOwner = false, granted = Access.READ))
        assertEquals(Access.NONE, PermissionRules.effective(Role.USER, isOwner = false, granted = null))
    }

    @Test
    fun `reader is read-only and only on granted accounts`() {
        assertEquals(Access.READ, PermissionRules.effective(Role.READER, isOwner = false, granted = Access.WRITE))
        assertEquals(Access.READ, PermissionRules.effective(Role.READER, isOwner = true, granted = null))
        assertEquals(Access.NONE, PermissionRules.effective(Role.READER, isOwner = false, granted = null))
    }
}

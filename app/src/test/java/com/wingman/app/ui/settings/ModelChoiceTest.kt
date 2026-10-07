package com.wingman.app.ui.settings

import com.wingman.app.ai.ModelFiles
import com.wingman.app.ai.guessModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which model an imported file is: by its size and hash, else (for "Use anyway") by its name. */
class ModelChoiceTest {

    @Test
    fun `both releases are recognised by size and hash`() {
        assertEquals(
            ModelFiles.E2B,
            ModelFiles.identify(2_588_147_712L, "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c"),
        )
        assertEquals(
            ModelFiles.E4B,
            ModelFiles.identify(3_659_530_240L, "0b2a8980ce155fd97673d8e820b4d29d9c7d99b8fa6806f425d969b145bd52e0"),
        )
        assertNull(ModelFiles.identify(2_588_147_712L, "0".repeat(64)))
        assertNull(ModelFiles.identify(1_258_291_200L, "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c"))
    }

    @Test
    fun `the old constants still describe E2B`() {
        assertEquals("gemma-4-E2B-it.litertlm", ModelFiles.MODEL_FILE_NAME)
        assertEquals(ModelFiles.E2B.size, ModelFiles.EXPECTED_SIZE)
        assertEquals(ModelFiles.E2B.sha256, ModelFiles.EXPECTED_SHA256)
    }

    @Test
    fun `an unrecognised file goes in under the model its name says`() {
        assertEquals(ModelFiles.E4B, guessModel("gemma-4-E4B-it.litertlm"))
        assertEquals(ModelFiles.E4B, guessModel("Gemma-4-e4b (1).litertlm"))
        assertEquals(ModelFiles.E2B, guessModel("gemma-4-E2B-it.litertlm"))
        assertEquals(ModelFiles.E2B, guessModel("model.bin"))
        assertEquals(ModelFiles.E2B, guessModel(null))
    }

    @Test
    fun `both known models have their own file names`() {
        assertEquals(listOf("gemma-4-E2B-it.litertlm", "gemma-4-E4B-it.litertlm"), ModelFiles.KNOWN.map { it.fileName })
    }
}

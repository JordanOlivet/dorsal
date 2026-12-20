package io.lakio.dorsal.data.remote

import io.lakio.dorsal.domain.ModelOption
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// The `agentSession.modelCatalog` union (docs/PROTOCOL.md section 7): the settled branch read into
// the models the launch offers, every other branch read as no models. The settled shapes are the
// probe of 2026-12-20; the provisional and unavailable branches were never seen live and are read
// as the sources define them.
class ModelCatalogTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun catalog(text: String) = json.parseToJsonElement(text).jsonObject

    @Test
    fun `a settled catalog maps its models by id and label`() {
        val result = catalog(
            """{"origin":"probe","fetchedAt":1797783416855,"models":[
                {"id":"claude-opus-5-5","resolvedModel":"claude-opus-5-5","label":"Opus 5.5",
                 "description":"For complex work","isDefault":true,"defaultEffort":"high",
                 "efforts":[{"value":"low","label":"Low"},{"value":"high","label":"High"}],
                 "supportsFastMode":true,"chatEfforts":[{"value":"ultracode","label":"Ultracode"}]},
                {"id":"claude-sonnet-5-5","label":"Sonnet 5.5","isDefault":false,
                 "efforts":[{"value":"low","label":"Low"}]}]}"""
        )
        assertEquals(
            listOf(ModelOption("claude-opus-5-5", "Opus 5.5"), ModelOption("claude-sonnet-5-5", "Sonnet 5.5")),
            parseModelCatalog(result),
        )
    }

    @Test
    fun `a row with empty efforts and effortsKnown still yields its model`() {
        val result = catalog(
            """{"origin":"probe","models":[
                {"id":"opencode/big-pickle","label":"OpenCode / Big Pickle","isDefault":false,
                 "efforts":[],"effortsKnown":false}]}"""
        )
        assertEquals(
            listOf(ModelOption("opencode/big-pickle", "OpenCode / Big Pickle")),
            parseModelCatalog(result),
        )
    }

    @Test
    fun `a model without a label reads as its id`() {
        val result = catalog("""{"origin":"live-session","models":[{"id":"m1","isDefault":true,"efforts":[]}]}""")
        assertEquals(listOf(ModelOption("m1", "m1")), parseModelCatalog(result))
    }

    @Test
    fun `a row without an id is skipped`() {
        val result = catalog(
            """{"origin":"probe","models":[
                {"label":"No id","isDefault":false,"efforts":[]},
                {"id":"m1","label":"One","isDefault":true,"efforts":[]}]}"""
        )
        assertEquals(listOf(ModelOption("m1", "One")), parseModelCatalog(result))
    }

    @Test
    fun `an unknown origin yields no models`() {
        assertEquals(emptyList<ModelOption>(), parseModelCatalog(catalog("""{"origin":"unknown"}""")))
    }

    @Test
    fun `an unavailable answer yields no models`() {
        assertEquals(
            emptyList<ModelOption>(),
            parseModelCatalog(catalog("""{"origin":"unknown","unavailable":{"reason":"cliMissing"}}""")),
        )
        assertEquals(
            emptyList<ModelOption>(),
            parseModelCatalog(
                catalog("""{"origin":"unknown","unavailable":{"reason":"notSignedIn","account":"managed"}}""")
            ),
        )
    }

    @Test
    fun `a listing in progress keeps the provisional rows it names`() {
        val result = catalog(
            """{"origin":"probe","listingInProgress":true,"models":[
                {"id":"m1","label":"One","isDefault":true,"efforts":[]}]}"""
        )
        assertEquals(listOf(ModelOption("m1", "One")), parseModelCatalog(result))
    }

    @Test
    fun `a wait-expired provisional answer keeps the rows it names`() {
        val result = catalog(
            """{"origin":"probe","waitExpired":true,"listingInProgress":true,"models":[
                {"id":"m1","label":"One","isDefault":true,"efforts":[]}]}"""
        )
        assertEquals(listOf(ModelOption("m1", "One")), parseModelCatalog(result))
    }

    @Test
    fun `an answer without an origin reads as no models`() {
        assertEquals(emptyList<ModelOption>(), parseModelCatalog(catalog("""{"listingInProgress":true}""")))
        assertEquals(emptyList<ModelOption>(), parseModelCatalog(catalog("""{}""")))
    }

    @Test
    fun `a settled origin without models reads as no models`() {
        assertEquals(emptyList<ModelOption>(), parseModelCatalog(catalog("""{"origin":"probe","fetchedAt":1}""")))
    }

    @Test
    fun `describeCatalog reads an unavailable that is not an object as what it is`() {
        assertEquals("origin unknown", describeCatalog(catalog("""{"origin":"unknown","unavailable":null}""")))
        assertEquals("origin unknown", describeCatalog(catalog("""{"origin":"unknown","unavailable":"cliMissing"}""")))
    }

    @Test
    fun `the description of an empty catalog names what the host answered`() {
        assertEquals("origin unknown", describeCatalog(catalog("""{"origin":"unknown"}""")))
        assertEquals("unavailable cliMissing", describeCatalog(catalog("""{"unavailable":{"reason":"cliMissing"}}""")))
        assertEquals(
            "origin probe, listing in progress and wait expired",
            describeCatalog(catalog("""{"origin":"probe","listingInProgress":true,"waitExpired":true}""")),
        )
        assertEquals("no origin", describeCatalog(catalog("""{}""")))
    }
}

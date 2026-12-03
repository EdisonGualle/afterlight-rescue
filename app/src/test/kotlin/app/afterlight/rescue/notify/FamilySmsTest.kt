package app.afterlight.rescue.notify

import app.afterlight.protocol.LocationFix
import app.afterlight.protocol.LocationSource
import app.afterlight.protocol.SosTrigger
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs

/** Uses the shipped English templates, so a template whose placeholders drift from the builder fails here. */
class FamilySmsTest : FunSpec({
    val strings = shippedStrings()
    val texts = FamilySmsTexts(
        message = strings.getValue("sms_template"),
        automaticMessage = strings.getValue("sms_template_automatic"),
        position = strings.getValue("sms_position"),
        noPosition = strings.getValue("sms_no_position"),
        someone = strings.getValue("sms_someone"),
        sourceGnss = strings.getValue("sms_source_gnss"),
        sourceNetwork = strings.getValue("sms_source_network"),
        sourceFixedNode = strings.getValue("sms_source_fixed_node"),
    )
    // Quito, 25 m accuracy.
    val fix = LocationFix.of(-0.180653, -78.467838, 25, LocationSource.GNSS, 1_795_471_200_000L)
    fun compose(name: String = "Ana", position: LocationFix? = fix, trigger: SosTrigger = SosTrigger.MANUAL) =
        FamilySms.compose(texts, trigger, name, "10:42", "911", position) { "02/12/26 10:40" }

    test("an automatic SOS says so: the person did not send it and did not answer \"Are you OK?\"") {
        val text = compose(trigger = SosTrigger.AUTOMATIC_NO_RESPONSE)
        text shouldBe "AFTERLIGHT: SOS from Ana's phone at 10:42 (automatic: no response to \"Are you OK?\"). " +
            "Last known position: -0.18065,-78.46784 (±25 m, GPS, measured 02/12/26 10:40). " +
            "If you cannot reach them, call 911. This is an automatic message."
        text shouldNotContain "Ana sent"
        // A manual SOS keeps the normal template.
        compose(trigger = SosTrigger.MANUAL) shouldStartWith "AFTERLIGHT: Ana sent an SOS at 10:42. "
    }

    test("a known position goes in the SMS with accuracy, source and measurement time") {
        compose() shouldBe "AFTERLIGHT: Ana sent an SOS at 10:42. " +
            "Last known position: -0.18065,-78.46784 (±25 m, GPS, measured 02/12/26 10:40). " +
            "If you cannot reach them, call 911. This is an automatic message."
    }

    test("without a fix the SMS says so instead of inventing a position") {
        compose(position = null) shouldBe "AFTERLIGHT: Ana sent an SOS at 10:42. No known position. " +
            "If you cannot reach them, call 911. This is an automatic message."
    }

    test("a blank name becomes \"Someone\"") {
        compose(name = " ") shouldContain "AFTERLIGHT: Someone sent an SOS"
    }

    test("network and fixed-node fixes name their source") {
        compose(position = fix.copy(source = LocationSource.NETWORK)) shouldContain "(±25 m, network,"
        compose(position = fix.copy(source = LocationSource.FIXED_NODE)) shouldContain "(±25 m, fixed node,"
    }

    test("the text is the same whatever the phone's language") {
        val expected = compose()
        val original = Locale.getDefault()
        try {
            for (tag in listOf("es-EC", "de-DE", "fr-FR", "ar-EG", "hi-IN")) {
                Locale.setDefault(Locale.forLanguageTag(tag))
                compose() shouldBe expected
            }
        } finally {
            Locale.setDefault(original)
        }
    }

    test("property: every coordinate is written with a dot and five decimals and reads back within 1e-5") {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            checkAll(Arb.int(-LocationFix.MAX_LAT_E7..LocationFix.MAX_LAT_E7), Arb.int(-LocationFix.MAX_LON_E7..LocationFix.MAX_LON_E7)) { latE7, lonE7 ->
                val position = LocationFix(latE7, lonE7, 10, LocationSource.GNSS, 0)
                for (degrees in listOf(position.latitude, position.longitude)) {
                    val text = FamilySms.coordinate(degrees)
                    text shouldNotContain ","
                    text.substringAfter('.').length shouldBe 5
                    (abs(text.toDouble() - degrees) <= 0.000005 + 1e-9) shouldBe true
                }
            }
        } finally {
            Locale.setDefault(original)
        }
    }
})

/** Reads `<string>` entries from the app's English resources, with Android's \' and \" escapes. */
internal fun shippedStrings(): Map<String, String> {
    val file = listOf("src/main/res/values/strings.xml", "app/src/main/res/values/strings.xml").map(::File).first { it.exists() }
    val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
    return (0 until nodes.length).associate { index ->
        val node = nodes.item(index)
        node.attributes.getNamedItem("name").nodeValue to node.textContent.replace("\\'", "'").replace("\\\"", "\"")
    }
}

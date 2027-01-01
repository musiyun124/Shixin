package app.shixin.mail

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AttachmentMetadataTest {
    private fun file(path:List<Int> = listOf(0))=RemoteFile(path,"附件.txt","text/plain",3,"source","part")
    private fun item()=JSONObject().put("p",JSONArray(listOf(0))).put("n","附件.txt")
        .put("m","text/plain").put("s",3).put("src","source").put("id","part")
    private fun bad(value:Any) { assertThrows(Exception::class.java) { decodeRemoteFiles(JSONArray().put(value).toString()) } }

    @Test fun exactRoundTripIncludesUnknownEmptyAndLargeSizes() {
        val files=listOf(file(emptyList()),file(listOf(0)).copy(size=-1),file(listOf(1)).copy(size=Long.MAX_VALUE,partId=""))
        assertEquals(files,decodeRemoteFiles(encodeRemoteFiles(files)))
        assertEquals(emptyList<RemoteFile>(),decodeRemoteFiles("[]"))
    }
    @Test fun missingPathCannotBeSilentlyDroppedIntoEmptyList() { bad(item().apply { remove("p") }) }
    @Test fun wrongPathTypeInvalidatesWholeListing() { bad(item().put("p","0")) }
    @Test fun blankNamesMimeOrSourceCannotBeSkipped() {
        for(key in listOf("n","m","src")) bad(item().put(key,""))
    }
    @Test fun numericStringsDecimalsNullAndOverflowAreNotValidSizes() {
        for(size in listOf<Any>("3",3.5,JSONObject.NULL,"9223372036854775808",-2)) bad(item().put("s",size))
        bad(item().apply { remove("s") })
    }
    @Test fun nonStringFieldsNeverCoerceIntoMetadata() {
        for(key in listOf("n","m","src","id")) for(value in listOf<Any>(3,true,JSONObject.NULL)) bad(item().put(key,value))
    }
    @Test fun pathRejectsNegativeCoercedDecimalAndDeepIndices() {
        for(value in listOf<Any>(-1,"0",0.5,2147483648L,JSONObject.NULL)) bad(item().put("p",JSONArray().put(value)))
        bad(item().put("p",JSONArray(List(11){0})))
    }
    @Test fun malformedSecondEntryMustNotReturnValidFirstEntry() {
        val raw=JSONArray().put(item()).put(item().apply { remove("p") }).toString()
        assertThrows(Exception::class.java) { decodeRemoteFiles(raw) }
    }
    @Test fun duplicatePathsAndMixedSourcesInvalidateCache() {
        for(items in listOf(listOf(file(),file()),listOf(file(),file(listOf(1)).copy(source="other")))) {
            assertThrows(Exception::class.java) { decodeRemoteFiles(encodeRemoteFiles(items)) }
        }
    }
    @Test fun unsafeUnsanitizedNamesAndMimeMustMissRatherThanMutate() {
        bad(item().put("n","../private.txt"))
        bad(item().put("m","TEXT/PLAIN"))
        bad(item().put("m","multipart/mixed"))
    }
    @Test fun wrongTopLevelMalformedAndTrailingPayloadFail() {
        for(raw in listOf("{}","null","[", "[] garbage", "[] []")) {
            assertThrows(Exception::class.java) { decodeRemoteFiles(raw) }
        }
    }
    @Test fun listingLengthAndRawLengthAreBounded() {
        val many=List(257){file(listOf(it))}
        assertThrows(Exception::class.java) { decodeRemoteFiles(encodeRemoteFiles(many)) }
        assertThrows(Exception::class.java) { decodeRemoteFiles(" ".repeat(1024*1024+1)) }
    }
    @Test fun cacheEnvelopeBindsEmptyListingToExactSource() {
        val raw=encodeRemoteFileCache("source",emptyList())
        assertEquals(emptyList<RemoteFile>(),decodeRemoteFileCache(raw,"source"))
        assertThrows(Exception::class.java) { decodeRemoteFileCache(raw,"other-route-or-validity") }
        assertThrows(Exception::class.java) { decodeRemoteFileCache("[]","source") }
    }
    @Test fun cacheEnvelopeRejectsMissingCoercedAndInconsistentSource() {
        val invalid=listOf(
            "{}", "{\"source\":3,\"files\":[]}", "{\"source\":\"source\",\"files\":{}}",
            JSONObject().put("source","source").put("files",JSONArray(encodeRemoteFiles(listOf(file().copy(source="other"))))).toString(),
            encodeRemoteFileCache("source",emptyList()) + " junk")
        for(raw in invalid) assertThrows(Exception::class.java) { decodeRemoteFileCache(raw,"source") }
        assertThrows(Exception::class.java) { encodeRemoteFileCache("source",listOf(file().copy(source="other"))) }
    }
    @Test fun cacheEnvelopeRoundTripUsesProductionStrictEntryDecoder() {
        val files=listOf(file())
        assertEquals(files,decodeRemoteFileCache(encodeRemoteFileCache("source",files),"source"))
        val malformed=JSONObject().put("source","source").put("files",JSONArray().put(item().apply { remove("p") })).toString()
        assertThrows(Exception::class.java) { decodeRemoteFileCache(malformed,"source") }
    }
    @Test fun imageSampleBoundsUseCeilingAndRejectBombDimensions() {
        assertEquals(1,attachmentImageSample(1600,1600))
        assertEquals(2,attachmentImageSample(3199,100))
        assertEquals(4,attachmentImageSample(3201,100))
        for(pair in listOf(0 to 10,10 to -1,32769 to 1,32768 to 32768)) {
            assertThrows(IllegalArgumentException::class.java) { attachmentImageSample(pair.first,pair.second) }
        }
    }
}

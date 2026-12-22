package app.grocerylist.shared

/** Invented data. [json] is the canonical text of [state]; EncodeVectorTest checks that encode gives it. */
object Fixture {
    const val K1 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    const val K2 = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"
    const val SIG = "0f1e2d3c4b5a69780f1e2d3c4b5a69780f1e2d3c4b5a69780f1e2d3c4b5a69780f1e2d3c4b5a69780f1e2d3c4b5a69780f1e2d3c4b5a69780f1e2d3c4b5a6978"
    const val INV_SECRET = "Zz9_-aB0cD1eF2gH3iJ4kA"

    val json = """{"v":1,"id":"Ab3dE5fG7hJ9kLmN2pQrSA","hi":40,"name":[3,"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef","Weekly"],"cn":[21,"fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210","Ana"],"cats":{"CAT00001":{"n":[2,"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef","Fruit"],"p":[1,"fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210","b"],"d":[4,"fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210",false]},"CAT00002":{"n":[5,"fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210","Drinks"],"p":[6,"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef","c"],"d":[7,"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",true]}},"items":{"APP00001":{"n":[8,"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef","Apple"],"u":[9,"fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210","kg"],"b":[10,"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",true],"q":[11,"fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210",2],"c":[12,"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef","CAT00001"],"p":[13,"fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210","ab"],"t":[["0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",0,0],["fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210",3,1]],"k":[14,"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",2,[["0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",1,0],["fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210",3,1]]]},"BAN00002":{"n":[15,"fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210","Ba\"na\\na\u000a"],"u":[16,"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",null],"b":[17,"fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210",false],"q":[18,"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",null],"c":[19,"fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210","CAT00002"],"p":[20,"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef","b"],"t":[],"k":null}},"dead":["DEAD0001"],"adds":[["fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210","Dana\u000a","0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef","0f1e2d3c4b5a69780f1e2d3c4b5a69780f1e2d3c4b5a69780f1e2d3c4b5a69780f1e2d3c4b5a69780f1e2d3c4b5a69780f1e2d3c4b5a69780f1e2d3c4b5a6978","NVT00001"]],"inv":{"NVT00001":{"s":"Zz9_-aB0cD1eF2gH3iJ4kA","t":1798000000,"c":false,"o":false}},"relays":["nos.lol","relay.damus.io"]}"""

    fun state() = ListState(
        id = "Ab3dE5fG7hJ9kLmN2pQrSA",
        hi = 40,
        name = Field(Stamp(3, K1), "Weekly"),
        creatorName = Field(Stamp(21, K2), "Ana"),
        categories = mapOf(
            "CAT00001" to CategoryRecord(
                Field(Stamp(2, K1), "Fruit"), Field(Stamp(1, K2), "b"), Field(Stamp(4, K2), false)),
            "CAT00002" to CategoryRecord(
                Field(Stamp(5, K2), "Drinks"), Field(Stamp(6, K1), "c"), Field(Stamp(7, K1), true)),
        ),
        items = mapOf(
            "APP00001" to ItemRecord(
                name = Field(Stamp(8, K1), "Apple"),
                unit = Field(Stamp(9, K2), "kg"),
                toBuy = Field(Stamp(10, K1), true),
                buyQty = Field(Stamp(11, K2), 2L),
                categoryId = Field(Stamp(12, K1), "CAT00001"),
                position = Field(Stamp(13, K2), "ab"),
                tallies = mapOf(K2 to Tally(3, 1), K1 to Tally(0, 0)),
                count = CountRecord(Stamp(14, K1), 2, mapOf(K1 to Tally(1, 0), K2 to Tally(3, 1))),
            ),
            "BAN00002" to ItemRecord(
                name = Field(Stamp(15, K2), "Ba\"na\\na\n"),
                unit = Field(Stamp(16, K1), null),
                toBuy = Field(Stamp(17, K2), false),
                buyQty = Field(Stamp(18, K1), null),
                categoryId = Field(Stamp(19, K2), "CAT00002"),
                position = Field(Stamp(20, K1), "b"),
                tallies = emptyMap(),
                count = null,
            ),
        ),
        deletedItems = setOf("DEAD0001"),
        adds = setOf(AddRecord(K2, "Dana\n", K1, SIG, "NVT00001")),
        invitations = mapOf("NVT00001" to Invitation("NVT00001", INV_SECRET, 1798000000L, false, false)),
        relays = setOf("nos.lol", "relay.damus.io"),
    )
}

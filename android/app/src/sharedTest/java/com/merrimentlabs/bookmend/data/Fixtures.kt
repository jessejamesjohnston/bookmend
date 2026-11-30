package com.merrimentlabs.bookmend.data

/** Excerpts shaped like Google's catalogs, with the awkward cases mixed in. */
object CatalogFixtures {
    val chromeOs = """
    [
      {"channel":"STABLE","name":"Acer Chromebook 514 (CB514-2H, CB514-2HT)","manufacturer":"Acer",
       "hwidmatch":"^SPHERION.*","url":"https://dl.google.com/a_stable.zip","sha1":"aa11",
       "filesize":4500000000,"zipfilesize":1700000000,"version":"16700.68.0"},
      {"channel":"BETA","name":"Acer Chromebook 514 (CB514-2H, CB514-2HT)","manufacturer":"Acer",
       "hwidmatch":"^SPHERION.*","url":"https://dl.google.com/a_beta.zip","sha1":"aa22","filesize":4500000000,"zipfilesize":1700000000,"version":"16868.9.0"},
      {"channel":"LTC","name":"Acer Chromebook 514 (CB514-2H, CB514-2HT)","manufacturer":"Acer",
       "hwidmatch":"^SPHERION.*","url":"https://dl.google.com/a_ltc.zip","sha1":"aa33","filesize":4500000000,"zipfilesize":1700000000,"version":"16700.68.0"},
      {"channel":"STABLE","name":"Lenovo Chromebook Plus (14\", 10)","manufacturer":"Lenovo",
       "hwidmatch":"^NAVI-SNEN.*","url":"https://dl.google.com/n.zip","sha1":"bb11","filesize":4294967296},
      {"channel":"STABLE","name":"Broken pattern","manufacturer":"Acme","hwidmatch":"^(UNCLOSED",
       "url":"https://dl.google.com/broken.zip"},
      {"channel":"STABLE","name":"No URL","manufacturer":"Acme","hwidmatch":"^NOURL.*"},
      {"channel":"stable","name":"  Spaced  ","url":"https://dl.google.com/s.zip","sha1":""}
    ]
    """.trimIndent()

    val flex = """
    [{"channel":"STABLE","name":"ChromeOS Flex","manufacturer":"Google","url":"https://dl.google.com/flex.zip","sha1":"ff00"}]
    """.trimIndent()

    val googlebook = """
    [
      {"channel":"STABLE","device":"ruby","file":"recovery.zip","filesize":19069493760,"manufacturer":"Lenovo",
       "md5":"3ffdac37db9c80bc90a1384c0afdd73e","model":"Lenovo Googlebook 15","name":"Lenovo Googlebook 15",
       "url":"https://dl.google.com/device/recovery/ruby-user/16693588/recovery.zip","zipfilesize":1,
       "buildidentifier":"16693588"},
      {"channel":"STABLE","device":"quartz","manufacturer":"HP","model":"HP Googlebook 14",
       "url":"https://dl.google.com/device/recovery/quartz-user/16693588/recovery.zip","md5":"b611bc540e60288a199ae01e2ed17949",
       "filesize":19230966272,"zipfilesize":7700000000},
      {"channel":"STABLE","device":"nourl","manufacturer":"HP","name":"No URL"}
    ]
    """.trimIndent()
}

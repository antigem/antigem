package ai.antigem.data.local

/**
 * One package mirror offered by Termux. The URLs come from the official mirror list maintained in
 * termux/termux-tools (mirrors/) and cover the main, root and X11 repositories.
 */
data class TermuxMirror(
    val id: String,
    val name: String,
    val region: TermuxMirrorRegion,
    val main: String,
    val root: String,
    val x11: String
) {
    val host: String get() = main.substringAfter("://").substringBefore('/')
}

enum class TermuxMirrorRegion {
    DEFAULT, CHINESE_MAINLAND, ASIA, EUROPE, NORTH_AMERICA, OCEANIA, RUSSIA, SOUTH_AMERICA
}

object TermuxMirrors {
    /** Every mirror selectable by termux-change-repo, plus the default Cloudflare endpoint. */
    val all: List<TermuxMirror> = listOf(
        // default / official
        TermuxMirror(
            id = "packages.termux.dev",
            name = "Termux official",
            region = TermuxMirrorRegion.DEFAULT,
            main = "https://packages.termux.dev/apt/termux-main",
            root = "https://packages.termux.dev/apt/termux-root",
            x11 = "https://packages.termux.dev/apt/termux-x11"
        ),
        TermuxMirror(
            id = "packages-cf.termux.dev",
            name = "Termux official (Cloudflare CDN)",
            region = TermuxMirrorRegion.DEFAULT,
            main = "https://packages-cf.termux.dev/apt/termux-main",
            root = "https://packages-cf.termux.dev/apt/termux-root",
            x11 = "https://packages-cf.termux.dev/apt/termux-x11"
        ),
        // chinese_mainland
        TermuxMirror(
            id = "mirror.iscas.ac.cn",
            name = "Institute of Software, CAS",
            region = TermuxMirrorRegion.CHINESE_MAINLAND,
            main = "https://mirror.iscas.ac.cn/termux/apt/termux-main",
            root = "https://mirror.iscas.ac.cn/termux/apt/termux-root",
            x11 = "https://mirror.iscas.ac.cn/termux/apt/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.nyist.edu.cn",
            name = "Nanyang Institute of Technology",
            region = TermuxMirrorRegion.CHINESE_MAINLAND,
            main = "https://mirror.nyist.edu.cn/termux/apt/termux-main",
            root = "https://mirror.nyist.edu.cn/termux/apt/termux-root",
            x11 = "https://mirror.nyist.edu.cn/termux/apt/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.sjtu.edu.cn",
            name = "Shanghai Jiao Tong University (SJTUG)",
            region = TermuxMirrorRegion.CHINESE_MAINLAND,
            main = "https://mirror.sjtu.edu.cn/termux/termux-main/",
            root = "https://mirror.sjtu.edu.cn/termux/termux-root/",
            x11 = "https://mirror.sjtu.edu.cn/termux/termux-x11/"
        ),
        TermuxMirror(
            id = "mirrors.aliyun.com",
            name = "Alibaba Cloud",
            region = TermuxMirrorRegion.CHINESE_MAINLAND,
            main = "https://mirrors.aliyun.com/termux/termux-main",
            root = "https://mirrors.aliyun.com/termux/termux-root",
            x11 = "https://mirrors.aliyun.com/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirrors.bfsu.edu.cn",
            name = "Beijing Foreign Studies University",
            region = TermuxMirrorRegion.CHINESE_MAINLAND,
            main = "https://mirrors.bfsu.edu.cn/termux/apt/termux-main",
            root = "https://mirrors.bfsu.edu.cn/termux/apt/termux-root",
            x11 = "https://mirrors.bfsu.edu.cn/termux/apt/termux-x11"
        ),
        TermuxMirror(
            id = "mirrors.cernet.edu.cn",
            name = "CERNET",
            region = TermuxMirrorRegion.CHINESE_MAINLAND,
            main = "https://mirrors.cernet.edu.cn/termux/apt/termux-main",
            root = "https://mirrors.cernet.edu.cn/termux/apt/termux-root",
            x11 = "https://mirrors.cernet.edu.cn/termux/apt/termux-x11"
        ),
        TermuxMirror(
            id = "mirrors.cqupt.edu.cn",
            name = "Chongqing University of Posts and Telecommunications",
            region = TermuxMirrorRegion.CHINESE_MAINLAND,
            main = "https://mirrors.cqupt.edu.cn/termux/termux-main",
            root = "https://mirrors.cqupt.edu.cn/termux/termux-root",
            x11 = "https://mirrors.cqupt.edu.cn/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirrors.hust.edu.cn",
            name = "Huazhong University of Science and Technology",
            region = TermuxMirrorRegion.CHINESE_MAINLAND,
            main = "https://mirrors.hust.edu.cn/termux/apt/termux-main",
            root = "https://mirrors.hust.edu.cn/termux/apt/termux-root",
            x11 = "https://mirrors.hust.edu.cn/termux/apt/termux-x11"
        ),
        TermuxMirror(
            id = "mirrors.nju.edu.cn",
            name = "Nanjing University",
            region = TermuxMirrorRegion.CHINESE_MAINLAND,
            main = "https://mirrors.nju.edu.cn/termux/apt/termux-main",
            root = "https://mirrors.nju.edu.cn/termux/apt/termux-root",
            x11 = "https://mirrors.nju.edu.cn/termux/apt/termux-x11"
        ),
        TermuxMirror(
            id = "mirrors.pku.edu.cn",
            name = "Peking University",
            region = TermuxMirrorRegion.CHINESE_MAINLAND,
            main = "https://mirrors.pku.edu.cn/termux/termux-main/",
            root = "https://mirrors.pku.edu.cn/termux/termux-root/",
            x11 = "https://mirrors.pku.edu.cn/termux/termux-x11/"
        ),
        TermuxMirror(
            id = "mirrors.sau.edu.cn",
            name = "Shenyang Aerospace University",
            region = TermuxMirrorRegion.CHINESE_MAINLAND,
            main = "https://mirrors.sau.edu.cn/termux/apt/termux-main",
            root = "https://mirrors.sau.edu.cn/termux/apt/termux-root",
            x11 = "https://mirrors.sau.edu.cn/termux/apt/termux-x11"
        ),
        TermuxMirror(
            id = "mirrors.sdu.edu.cn",
            name = "Shandong University",
            region = TermuxMirrorRegion.CHINESE_MAINLAND,
            main = "https://mirrors.sdu.edu.cn/termux/termux-main",
            root = "https://mirrors.sdu.edu.cn/termux/termux-root",
            x11 = "https://mirrors.sdu.edu.cn/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirrors.sustech.edu.cn",
            name = "Southern University of Science and Technology",
            region = TermuxMirrorRegion.CHINESE_MAINLAND,
            main = "https://mirrors.sustech.edu.cn/termux/apt/termux-main",
            root = "https://mirrors.sustech.edu.cn/termux/apt/termux-root",
            x11 = "https://mirrors.sustech.edu.cn/termux/apt/termux-x11"
        ),
        TermuxMirror(
            id = "mirrors.tuna.tsinghua.edu.cn",
            name = "Tsinghua University (TUNA)",
            region = TermuxMirrorRegion.CHINESE_MAINLAND,
            main = "https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main",
            root = "https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-root",
            x11 = "https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-x11"
        ),
        TermuxMirror(
            id = "mirrors.ustc.edu.cn",
            name = "USTC LUG",
            region = TermuxMirrorRegion.CHINESE_MAINLAND,
            main = "https://mirrors.ustc.edu.cn/termux/termux-main",
            root = "https://mirrors.ustc.edu.cn/termux/termux-root",
            x11 = "https://mirrors.ustc.edu.cn/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirrors.zju.edu.cn",
            name = "Zhejiang University",
            region = TermuxMirrorRegion.CHINESE_MAINLAND,
            main = "https://mirrors.zju.edu.cn/termux/apt/termux-main",
            root = "https://mirrors.zju.edu.cn/termux/apt/termux-root",
            x11 = "https://mirrors.zju.edu.cn/termux/apt/termux-x11"
        ),
        // asia
        TermuxMirror(
            id = "linux.domainesia.com",
            name = "DomaiNesia",
            region = TermuxMirrorRegion.ASIA,
            main = "https://linux.domainesia.com/applications/termux/termux-main",
            root = "https://linux.domainesia.com/applications/termux/termux-root",
            x11 = "https://linux.domainesia.com/applications/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.freedif.org",
            name = "Freedif (karibu)",
            region = TermuxMirrorRegion.ASIA,
            main = "https://mirror.freedif.org/termux/termux-main",
            root = "https://mirror.freedif.org/termux/termux-root",
            x11 = "https://mirror.freedif.org/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.jeonnam.school",
            name = "Jeonnam High School",
            region = TermuxMirrorRegion.ASIA,
            main = "https://mirror.jeonnam.school/termux/termux-main",
            root = "https://mirror.jeonnam.school/termux/termux-root",
            x11 = "https://mirror.jeonnam.school/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.meowsmp.net",
            name = "MeowIce",
            region = TermuxMirrorRegion.ASIA,
            main = "https://mirror.meowsmp.net/termux/termux-main",
            root = "https://mirror.meowsmp.net/termux/termux-root",
            x11 = "https://mirror.meowsmp.net/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.nag.albony.in",
            name = "Albonycal",
            region = TermuxMirrorRegion.ASIA,
            main = "https://mirror.nag.albony.in/termux/termux-main",
            root = "https://mirror.nag.albony.in/termux/termux-root",
            x11 = "https://mirror.nag.albony.in/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.nevacloud.com",
            name = "Nevacloud",
            region = TermuxMirrorRegion.ASIA,
            main = "https://mirror.nevacloud.com/applications/termux/termux-main",
            root = "https://mirror.nevacloud.com/applications/termux/termux-root",
            x11 = "https://mirror.nevacloud.com/applications/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.rinarin.dev",
            name = "Bombyeol",
            region = TermuxMirrorRegion.ASIA,
            main = "https://mirror.rinarin.dev/termux/termux-main",
            root = "https://mirror.rinarin.dev/termux/termux-root",
            x11 = "https://mirror.rinarin.dev/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.twds.com.tw",
            name = "Taiwan Digital Streaming",
            region = TermuxMirrorRegion.ASIA,
            main = "https://mirror.twds.com.tw/termux/termux-main",
            root = "https://mirror.twds.com.tw/termux/termux-root",
            x11 = "https://mirror.twds.com.tw/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirrors.cbrx.io",
            name = "CyberRex0",
            region = TermuxMirrorRegion.ASIA,
            main = "https://mirrors.cbrx.io/apt/termux/termux-main",
            root = "https://mirrors.cbrx.io/apt/termux/termux-root",
            x11 = "https://mirrors.cbrx.io/apt/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirrors.in.sahilister.net",
            name = "sahilister",
            region = TermuxMirrorRegion.ASIA,
            main = "https://mirrors.in.sahilister.net/termux/termux-main/",
            root = "https://mirrors.in.sahilister.net/termux/termux-root/",
            x11 = "https://mirrors.in.sahilister.net/termux/termux-x11/"
        ),
        TermuxMirror(
            id = "mirrors.krnk.org",
            name = "KuronekoServer",
            region = TermuxMirrorRegion.ASIA,
            main = "https://mirrors.krnk.org/apt/termux/termux-main",
            root = "https://mirrors.krnk.org/apt/termux/termux-root",
            x11 = "https://mirrors.krnk.org/apt/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirrors.nguyenhoang.cloud",
            name = "Nguyen Hoang",
            region = TermuxMirrorRegion.ASIA,
            main = "https://mirrors.nguyenhoang.cloud/termux/termux-main",
            root = "https://mirrors.nguyenhoang.cloud/termux/termux-root",
            x11 = "https://mirrors.nguyenhoang.cloud/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirrors.ravidwivedi.in",
            name = "Ravi",
            region = TermuxMirrorRegion.ASIA,
            main = "https://mirrors.ravidwivedi.in/termux/termux-main",
            root = "https://mirrors.ravidwivedi.in/termux/termux-root",
            x11 = "https://mirrors.ravidwivedi.in/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirrors.saswata.cc",
            name = "Saswata",
            region = TermuxMirrorRegion.ASIA,
            main = "https://mirrors.saswata.cc/termux/termux-main",
            root = "https://mirrors.saswata.cc/termux/termux-root",
            x11 = "https://mirrors.saswata.cc/termux/termux-x11"
        ),
        TermuxMirror(
            id = "termux.niranjan.co",
            name = "Niranjan Fartare",
            region = TermuxMirrorRegion.ASIA,
            main = "https://termux.niranjan.co/termux-main",
            root = "https://termux.niranjan.co/termux-root",
            x11 = "https://termux.niranjan.co/termux-x11"
        ),
        TermuxMirror(
            id = "tmx.xvx.my.id",
            name = "MyDapitt",
            region = TermuxMirrorRegion.ASIA,
            main = "https://tmx.xvx.my.id/apt/termux-main",
            root = "https://tmx.xvx.my.id/apt/termux-root",
            x11 = "https://tmx.xvx.my.id/apt/termux-x11"
        ),
        // europe
        TermuxMirror(
            id = "ftp.agdsn.de",
            name = "AG DSN Dresden",
            region = TermuxMirrorRegion.EUROPE,
            main = "https://ftp.agdsn.de/termux/termux-main",
            root = "https://ftp.agdsn.de/termux/termux-root",
            x11 = "https://ftp.agdsn.de/termux/termux-x11"
        ),
        TermuxMirror(
            id = "ftp.fau.de",
            name = "FAU",
            region = TermuxMirrorRegion.EUROPE,
            main = "https://ftp.fau.de/termux/termux-main",
            root = "https://ftp.fau.de/termux/termux-root",
            x11 = "https://ftp.fau.de/termux/termux-x11"
        ),
        TermuxMirror(
            id = "ftp.icm.edu.pl",
            name = "ICM, Warsaw University",
            region = TermuxMirrorRegion.EUROPE,
            main = "https://ftp.icm.edu.pl/pub/Linux/dist/termux/termux-main",
            root = "https://ftp.icm.edu.pl/pub/Linux/dist/termux/termux-root",
            x11 = "https://ftp.icm.edu.pl/pub/Linux/dist/termux/termux-x11"
        ),
        TermuxMirror(
            id = "grimler.se",
            name = "grimler",
            region = TermuxMirrorRegion.EUROPE,
            main = "https://grimler.se/termux/termux-main",
            root = "https://grimler.se/termux/termux-root",
            x11 = "https://grimler.se/termux/termux-x11"
        ),
        TermuxMirror(
            id = "is.mirror.flokinet.net",
            name = "FlokiNET (Iceland)",
            region = TermuxMirrorRegion.EUROPE,
            main = "https://is.mirror.flokinet.net/termux/termux-main",
            root = "https://is.mirror.flokinet.net/termux/termux-root",
            x11 = "https://is.mirror.flokinet.net/termux/termux-x11"
        ),
        TermuxMirror(
            id = "md.mirrors.hacktegic.com",
            name = "amocrenco (Moldova)",
            region = TermuxMirrorRegion.EUROPE,
            main = "https://md.mirrors.hacktegic.com/termux/termux-main",
            root = "https://md.mirrors.hacktegic.com/termux/termux-root",
            x11 = "https://md.mirrors.hacktegic.com/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.accum.se",
            name = "ACC Umeå",
            region = TermuxMirrorRegion.EUROPE,
            main = "https://mirror.accum.se/mirror/termux.dev/termux-main",
            root = "https://mirror.accum.se/mirror/termux.dev/termux-root",
            x11 = "https://mirror.accum.se/mirror/termux.dev/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.autkin.net",
            name = "Andriy Utkin",
            region = TermuxMirrorRegion.EUROPE,
            main = "https://mirror.autkin.net/termux/termux-main",
            root = "https://mirror.autkin.net/termux/termux-root",
            x11 = "https://mirror.autkin.net/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.bouwhuis.network",
            name = "bouwhuis.network",
            region = TermuxMirrorRegion.EUROPE,
            main = "https://mirror.bouwhuis.network/termux/termux-main",
            root = "https://mirror.bouwhuis.network/termux/termux-root",
            x11 = "https://mirror.bouwhuis.network/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.cutie.dating",
            name = "CutiesDomain",
            region = TermuxMirrorRegion.EUROPE,
            main = "https://mirror.cutie.dating/termux/termux-main",
            root = "https://mirror.cutie.dating/termux/termux-root",
            x11 = "https://mirror.cutie.dating/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.leitecastro.com",
            name = "Tomás Leite de Castro",
            region = TermuxMirrorRegion.EUROPE,
            main = "https://mirror.leitecastro.com/termux/termux-main",
            root = "https://mirror.leitecastro.com/termux/termux-root",
            x11 = "https://mirror.leitecastro.com/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.sunred.org",
            name = "SunRed",
            region = TermuxMirrorRegion.EUROPE,
            main = "https://mirror.sunred.org/termux/termux-main",
            root = "https://mirror.sunred.org/termux/termux-root",
            x11 = "https://mirror.sunred.org/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirrors.medzik.dev",
            name = "M3DZIK",
            region = TermuxMirrorRegion.EUROPE,
            main = "https://mirrors.medzik.dev/termux/termux-main",
            root = "https://mirrors.medzik.dev/termux/termux-root",
            x11 = "https://mirrors.medzik.dev/termux/termux-x11"
        ),
        TermuxMirror(
            id = "nl.mirror.flokinet.net",
            name = "FlokiNET (Netherlands)",
            region = TermuxMirrorRegion.EUROPE,
            main = "https://nl.mirror.flokinet.net/termux/termux-main",
            root = "https://nl.mirror.flokinet.net/termux/termux-root",
            x11 = "https://nl.mirror.flokinet.net/termux/termux-x11"
        ),
        TermuxMirror(
            id = "ro.mirror.flokinet.net",
            name = "FlokiNET (Romania)",
            region = TermuxMirrorRegion.EUROPE,
            main = "https://ro.mirror.flokinet.net/termux/termux-main",
            root = "https://ro.mirror.flokinet.net/termux/termux-root",
            x11 = "https://ro.mirror.flokinet.net/termux/termux-x11"
        ),
        TermuxMirror(
            id = "termux.3san.dev",
            name = "Exosunandnet",
            region = TermuxMirrorRegion.EUROPE,
            main = "https://termux.3san.dev/termux/termux-main",
            root = "https://termux.3san.dev/termux/termux-root",
            x11 = "https://termux.3san.dev/termux/termux-x11"
        ),
        TermuxMirror(
            id = "termux.cdn.lumito.net",
            name = "LumitoLuma",
            region = TermuxMirrorRegion.EUROPE,
            main = "https://termux.cdn.lumito.net/termux-main",
            root = "https://termux.cdn.lumito.net/termux-root",
            x11 = "https://termux.cdn.lumito.net/termux-x11"
        ),
        TermuxMirror(
            id = "termux.librehat.com",
            name = "Librehat",
            region = TermuxMirrorRegion.EUROPE,
            main = "https://termux.librehat.com/apt/termux-main",
            root = "https://termux.librehat.com/apt/termux-root",
            x11 = "https://termux.librehat.com/apt/termux-x11"
        ),
        // north_america
        TermuxMirror(
            id = "gnlug.org",
            name = "GNLUG",
            region = TermuxMirrorRegion.NORTH_AMERICA,
            main = "https://gnlug.org/pub/termux/termux-main",
            root = "https://gnlug.org/pub/termux/termux-root",
            x11 = "https://gnlug.org/pub/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.csclub.uwaterloo.ca",
            name = "University of Waterloo CS Club",
            region = TermuxMirrorRegion.NORTH_AMERICA,
            main = "https://mirror.csclub.uwaterloo.ca/termux/termux-main",
            root = "https://mirror.csclub.uwaterloo.ca/termux/termux-root",
            x11 = "https://mirror.csclub.uwaterloo.ca/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.fcix.net",
            name = "FCIX",
            region = TermuxMirrorRegion.NORTH_AMERICA,
            main = "https://mirror.fcix.net/termux/termux-main",
            root = "https://mirror.fcix.net/termux/termux-root",
            x11 = "https://mirror.fcix.net/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.mwt.me",
            name = "mwt",
            region = TermuxMirrorRegion.NORTH_AMERICA,
            main = "https://mirror.mwt.me/termux/main",
            root = "https://mirror.mwt.me/termux/root",
            x11 = "https://mirror.mwt.me/termux/x11"
        ),
        TermuxMirror(
            id = "mirror.quantum5.ca",
            name = "quantum5",
            region = TermuxMirrorRegion.NORTH_AMERICA,
            main = "https://mirror.quantum5.ca/termux/termux-main",
            root = "https://mirror.quantum5.ca/termux/termux-root",
            x11 = "https://mirror.quantum5.ca/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirror.vern.cc",
            name = "vern.cc",
            region = TermuxMirrorRegion.NORTH_AMERICA,
            main = "https://mirror.vern.cc/termux/termux-main",
            root = "https://mirror.vern.cc/termux/termux-root",
            x11 = "https://mirror.vern.cc/termux/termux-x11"
        ),
        TermuxMirror(
            id = "mirrors.utermux.dev",
            name = "Utermux",
            region = TermuxMirrorRegion.NORTH_AMERICA,
            main = "https://mirrors.utermux.dev/termux/termux-main",
            root = "https://mirrors.utermux.dev/termux/termux-root",
            x11 = "https://mirrors.utermux.dev/termux/termux-x11"
        ),
        TermuxMirror(
            id = "plug-mirror.rcac.purdue.edu",
            name = "Purdue Linux User Group",
            region = TermuxMirrorRegion.NORTH_AMERICA,
            main = "https://plug-mirror.rcac.purdue.edu/termux/termux-main",
            root = "https://plug-mirror.rcac.purdue.edu/termux/termux-root",
            x11 = "https://plug-mirror.rcac.purdue.edu/termux/termux-x11"
        ),
        TermuxMirror(
            id = "termux.danyael.xyz",
            name = "Dan Yael",
            region = TermuxMirrorRegion.NORTH_AMERICA,
            main = "https://termux.danyael.xyz/termux/termux-main",
            root = "https://termux.danyael.xyz/termux/termux-root",
            x11 = "https://termux.danyael.xyz/termux/termux-x11"
        ),
        // oceania
        TermuxMirror(
            id = "mirrors.middlendian.com",
            name = "DiffieHellman",
            region = TermuxMirrorRegion.OCEANIA,
            main = "https://mirrors.middlendian.com/termux/termux-main",
            root = "https://mirrors.middlendian.com/termux/termux-root",
            x11 = "https://mirrors.middlendian.com/termux/termux-x11"
        ),
        // russia
        TermuxMirror(
            id = "mirror.mephi.ru",
            name = "MEPhI",
            region = TermuxMirrorRegion.RUSSIA,
            main = "http://mirror.mephi.ru/termux/termux-main",
            root = "http://mirror.mephi.ru/termux/termux-root",
            x11 = "http://mirror.mephi.ru/termux/termux-x11"
        ),
        TermuxMirror(
            id = "repository.su",
            name = "repository.su",
            region = TermuxMirrorRegion.RUSSIA,
            main = "https://repository.su/termux/termux-main/",
            root = "https://repository.su/termux/termux-root/",
            x11 = "https://repository.su/termux/termux-x11/"
        ),
        // south_america
        TermuxMirror(
            id = "mirror.ufscar.br",
            name = "UFSCar",
            region = TermuxMirrorRegion.SOUTH_AMERICA,
            main = "https://mirror.ufscar.br/termux/termux-main/",
            root = "https://mirror.ufscar.br/termux/termux-root/",
            x11 = "https://mirror.ufscar.br/termux/termux-x11/"
        ),
    )

    val official: TermuxMirror = all.first { it.id == "packages.termux.dev" }

    fun byId(id: String?): TermuxMirror? = id?.let { wanted -> all.firstOrNull { it.id == wanted } }

    val byRegion: Map<TermuxMirrorRegion, List<TermuxMirror>> = all.groupBy { it.region }
}

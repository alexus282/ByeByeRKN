package com.dostup.app.split

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

data class AppEntry(val packageName: String, val label: String)

object AppCatalog {
    /**
     * Services that refuse foreign IPs or nag about VPNs, so by default they bypass the tunnel.
     * Only installed ones are ever passed to the VPN builder.
     */
    val russianServices = setOf(
        "ru.sberbankmobile", "com.idamob.tinkoff.android", "ru.alfabank.mobile.android",
        "ru.vtb24.mobilebanking.android", "ru.raiffeisennews", "ru.psbank.mobile", "ru.mkb.mobile",
        "ru.gazprombank.android.mobilebank.app", "com.openbank", "ru.pochta.bank", "ru.sovcomcard.halva.v1",
        "ru.nspk.mirpay", "ru.nspk.sbpay",
        "ru.rostel", "ru.gosuslugi.pos", "ru.nalog.www", "ru.fns.lkfl", "ru.mos.app", "ru.mos.polls",
        "ru.ozon.app.android", "com.wildberries.ru", "com.avito.android", "ru.beru.android",
        "ru.yandex.searchplugin", "com.yandex.browser", "ru.yandex.taxi", "ru.yandex.yandexmaps",
        "ru.yandex.yandexnavi", "ru.yandex.music", "ru.yandex.mail", "ru.yandex.disk", "com.yandex.bank",
        "ru.kinopoisk", "ru.foodfox.client", "com.deliveryclub",
        "com.vkontakte.android", "ru.oneme.app", "ru.ok.android", "ru.mail.mailapp", "ru.rutube.app",
        "ru.mts.mymts", "ru.megafon.mlk", "ru.beeline.services", "ru.tele2.mytele2",
        "ru.dublgis.dgismobile", "ru.rzd.pass", "ru.aeroflot", "ru.sbermarket.android",
        "ru.lentaonline.mobile", "ru.perekrestok.app", "ru.myshop.vkusvill", "ru.magnit.express.android",
    )

    /** Iranian banks, payments, operators, maps, stores, media, and messengers (verified via CafeBazaar/Myket). */
    val iranianServices = setOf(
        // Banks & Neobanks
        "ir.bmi.bam.nativeweb", "com.pmb.mobile", "ir.tejaratbank.tata.mobile.android.tejarat",
        "ir.stts.bjt", "com.isc.bsinew", "app.sepino", "com.tosan.dara.sepah", "mob.banking.android.sepah",
        "com.samanpr.blu", "ir.mobillet.app", "mob.banking.android.pasargad", "com.dotin.wepod",
        "ir.zypod.app", "com.parsmobapp", "com.citydi.hplus", "co.redbank.app",
        "com.farazpardazan.enbank", "com.ada.mbank.mehr", "mob.banking.android.resalat",
        "com.tosan.dara.sina", "com.tosan.dara.day", "mob.banking.android.gardesh",
        "com.gardeshpay.app", "com.tosan.dara.postbank", "com.tosan.dara.sarmayeh",
        "ir.middleeastbank.www.meb_bank", "digital.neobank", "com.ada.mbank.bankette",
        // Payments, Bills, Insurance & Exchanges
        "com.sibche.aspardproject.app", "ir.tgbs.peccharge", "com.adpdigital.mbs.ayande",
        "ir.sep.sesoot", "com.sadadpsp.eva", "com.bpm.sekeh", "com.mydigipay.app.android",
        "com.ebcom.ewano", "ir.hafhashtad.android780", "setare_app.ymz.yma.setareyek",
        "com.tara360.tara.production", "ir.ayantech.ghabzino", "ir.itoll.mycarapp",
        "com.nar.bimito", "com.bimebazar.bimebazar", "market.nobitex", "ir.wallex.app",
        "com.tabdeal", "io.bitpin.app", "com.ramzinex.ramzinex",
        // Telecom & Public Services
        "ir.mci.ecareapp", "com.myirancell", "ir.rightel.myrightel", "ir.mobinnet.my",
        "com.nrdc.android.pyh", "ir.medu.shad",
        // Shopping, Classifieds & Services
        "com.digikala", "com.digikala.firebolt", "com.digikala.seller",
        "ir.divar", "com.sheypoor.mobile", "ir.torob", "ir.emalls.app", "ir.basalam.app",
        "com.snappmarket", "com.okala", "com.tapsi.tapsishop", "com.technolife",
        "com.bama.consumer", "com.takhfifan.takhfifan", "com.sanags.a4f3client",
        // Ride-Hailing, Food, Delivery, Maps & Travel
        "cab.snapp.passenger", "cab.snapp.passenger.play", "cab.snapp.driver",
        "com.zoodfood.android", "com.snapp_box.android", "com.snappbox.bikerapp",
        "taxi.tap30.passenger", "taxi.tap30.driver", "com.alopeyk.customer",
        "org.rajman.neshan.traffic.tehran.navigator", "ir.balad",
        "ir.alibaba", "com.mrbilit.app", "com.jabamaguest", "com.jajiga.app", "ir.otaghak.app",
        // Stores, Media, Streaming, Books & Sports
        "com.farsitel.bazaar", "ir.mservices.market", "com.aparat", "com.aparat.filimo",
        "com.shatelland.namava.mobile", "ir.filmnet.android", "net.telewebion", "tv.telewebion",
        "ir.IRIB.jk.MediaIRIB", "ir.irib.sepehrstb", "com.farakav.anten", "com.farakav.varzesh3",
        "ir.mservices.mybook", "com.fidibo.app",
        // Messengers
        "ir.eitaa.messenger", "ir.nasim", "ir.resaneh1.iptv", "app.rbmain.a",
        "mobi.mmdt.ottplus", "net.iGap", "com.gapafzar.messenger",
    )

    val defaultExcludedServices = russianServices + iranianServices

    /** Services that are blocked or throttled; the default list for "only selected apps" mode. */
    val blockedServices = setOf(
        "org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram",
        "com.google.android.youtube", "com.google.android.apps.youtube.music", "app.revanced.android.youtube",
        "com.discord", "com.instagram.android", "com.whatsapp", "com.whatsapp.w4b", "com.facebook.katana",
        "com.facebook.orca", "com.twitter.android", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
        "com.viber.voip", "com.snapchat.android", "com.reddit.frontpage", "com.linkedin.android",
        "com.openai.chatgpt", "com.anthropic.claude", "com.google.android.apps.bard", "org.signal.android",
        "com.patreon.android", "tv.twitch.android.app", "com.spotify.music", "com.soundcloud.android",
    )

    fun launchable(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != context.packageName }
            .map { AppEntry(it.packageName, pm.getApplicationLabel(it).toString()) }
            .sortedBy { it.label.lowercase() }
    }

    fun installedOnly(context: Context, packages: Collection<String>): List<String> {
        val pm = context.packageManager
        return packages.filter {
            try {
                pm.getApplicationInfo(it, 0)
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        }.sorted()
    }
}

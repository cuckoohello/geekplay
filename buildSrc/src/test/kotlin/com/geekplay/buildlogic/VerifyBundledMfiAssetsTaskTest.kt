package com.geekplay.buildlogic

import java.security.KeyPairGenerator
import java.util.Base64
import org.gradle.testfixtures.ProjectBuilder
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VerifyBundledMfiAssetsTaskTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun acceptsAValidCertificateAndPrivateKeyPair() {
        val task = task(
            certificateBytes = decode(CERTIFICATE_P7B),
            privateKeyBytes = decode(PRIVATE_KEY_PK8),
        )

        task.verifyAssets()
    }

    @Test
    fun rejectsMalformedCertificateData() {
        val task = task(
            certificateBytes = byteArrayOf(1, 2, 3),
            privateKeyBytes = decode(PRIVATE_KEY_PK8),
        )

        assertThrows(IllegalStateException::class.java, task::verifyAssets)
    }

    @Test
    fun rejectsAPrivateKeyThatDoesNotMatchTheCertificate() {
        val wrongKey = KeyPairGenerator.getInstance("RSA").apply {
            initialize(2_048)
        }.generateKeyPair().private.encoded
        val task = task(
            certificateBytes = decode(CERTIFICATE_P7B),
            privateKeyBytes = wrongKey,
        )

        assertThrows(IllegalStateException::class.java, task::verifyAssets)
    }

    private fun task(
        certificateBytes: ByteArray,
        privateKeyBytes: ByteArray,
    ): VerifyBundledMfiAssetsTask {
        val project = ProjectBuilder.builder()
            .withProjectDir(temporaryFolder.root)
            .build()
        val certificate = temporaryFolder.newFile("certificate.p7b").apply {
            writeBytes(certificateBytes)
        }
        val privateKey = temporaryFolder.newFile("identity.pk8").apply {
            writeBytes(privateKeyBytes)
        }
        return project.tasks.create(
            "verifyBundledMfiAssets",
            VerifyBundledMfiAssetsTask::class.java,
        ).apply {
            certificateFile.set(certificate)
            this.privateKeyFile.set(privateKey)
        }
    }

    private fun decode(value: String): ByteArray =
        Base64.getDecoder().decode(value.filterNot(Char::isWhitespace))

    private companion object {
        const val CERTIFICATE_P7B = """
            MIIC3QYJKoZIhvcNAQcCoIICzjCCAsoCAQExADALBgkqhkiG9w0BBwGgggKwMIIC
            rDCCAZQCCQCm9a77QF7mWDANBgkqhkiG9w0BAQsFADAYMRYwFAYDVQQDDA1HZWVr
            UGxheSBUZXN0MB4XDTI2MTAxMDE2NDgxMloXDTI2MTAxMTE2NDgxMlowGDEWMBQG
            A1UEAwwNR2Vla1BsYXkgVGVzdDCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoC
            ggEBAL+qwJz4HuFQXSmKPCYLmJ4tp3HgWD4tqBR1G04MeW434SqklwAdEmRGsR6v
            MaVFXpLoPglWOpDD4AE7sH4ixi+ShsdChHwYHRZj9vNW3kFX36g7dqy/QvxNIIJe
            zg831swR/PtkWrjpgK8xaWXe3Bo/rjPeWUEO7PY0s3JwVghg11v0ltnFJrn8yHyx
            cxzfsjDEH89az/GYH126e6w/dg9Izv/95YAcw8c231gFyhHANWD0xFTb04Q/TDZc
            1rDlbv8USPUZgoYPKWeD8fzkbyX8WiOWtZVkNxdCmSSKXQcJqI/81xo87/JP11D7
            EBOGGko6mukapj/IX/FnLP8M/V8CAwEAATANBgkqhkiG9w0BAQsFAAOCAQEAh55Q
            MCL4fP6aqAQgiH7BkJq4gV5/Ht8RooakSQDZ9QWpdg20ec9is1ip3Rw8POsqcLrT
            5rSvaXpSs9PkVc/qgW9yIoXbbwZvhPSrQJpysIEJBlxsQ2RvUpIv8+2WDrSrgnTC
            oFTJY/WuGaRqJzSaknouDexSKElim/BQT8zeawgsb9kvJwow1LfIz03m9gdInqhH4
            ICzO2Q9bYjOUctjkIntGwQc3SHKWRQWVKdqblbGDr4kZNa6nhwoZU4GfzC8Zucxy
            BpCTRccC6AaNEiQKFFCluGgtD+ArtfxCkDTGlW/d/IE49ZBERA1wGv3YLV3jx3am
            mAbuWKtf5N2C48ZW6EAMQA=
        """
        const val PRIVATE_KEY_PK8 = """
            MIIEvgIBADANBgkqhkiG9w0BAQEFAASCBKgwggSkAgEAAoIBAQC/qsCc+B7hUF0p
            ijwmC5ieLadx4Fg+LagUdRtODHluN+EqpJcAHRJkRrEerzGlRV6S6D4JVjqQw+AB
            O7B+IsYvkobHQoR8GB0WY/bzVt5BV9+oO3asv0L8TSCCXs4PN9bMEfz7ZFq46YC
            vMWll3twaP64z3llBDuz2NLNycFYIYNdb9JbZxSa5/Mh8sXMc37IwxB/PWs/xmB
            9dunusP3YPSM7//eWAHMPHNt9YBcoRwDVg9MRU29OEP0w2XNaw5W7/FEj1GYKGDy
            lng/H85G8l/FojlrWVZDcXQpkkil0HCaiP/NcaPO/yT9dQ+xAThhpKOprpGqY/yF
            /xZyz/DP1fAgMBAAECggEAN6bHuIwew0NHWalmn5FcZglRhjIizSMKm64JGJdspsEY
            4v3ZTlIipfUUtpkd7CQBOtyuLp3X8XK+Vv1S2L0WGHgOJEs/Fp0VzQuHh85gSE7Q
            hROG+M+sDoACgXgvkqGe/6/1abUQ1oIOOFA7jzWvaPu2hB76gXZo/W/97quJf3LF
            6A770LCAUxUpDaB+r5kSyl7VGklPVuxojaDvF7Y+0MZ+cmlOk+GAigJAz7bRjgR0W
            UXsLU3pnlDWmA9GVYA3d/1FmabMvmZoFaz2zs5WwRfnUOYTHmLVbh6OOz3U9WtVr
            VKTMKRPVNut27lB7s7PGozrGo9GiyQdD3snkSWF6QKBgQDwEeECSbSRbu5uWlnAb
            TOckW650hzLsgiN/2rIlk+0D28N8MMKS5iHHZ9xfb/twzR4XOYPHbbtulVWtgq8T
            LhQoQNNEAqya4/4tvo1SpaZd3DFcFAslgHHK1gQlBBwTfhnem+ezBYOdiFoR0MfP
            MVKlAeiLSQ2zVtlMc5ZcGSzBQKBgQDMYqS28KCSclwRsRmbhMX5/0J2pINfY+ayj
            ow6oYWa+LddaczBfl+O2rY2W9vORwMQF7xa5r80zzjEzV5hadwJce07I5ifJRGpX
            P5J52NhDPbMBbYPwGk048b1ZzAM/l/D+Xi138MV78i+xPU5eLgYTNH+FQflaXvld
            SGCf3skEwKBgQDBFyBLnszFTNwpljIqO6sPe0n726udioym6ZER1RQ2V1OTetrlJP
            iBdKoRtnrw2dkSFmZUMio3+284VyM7YNm+wELPcN+psioSedm1k1CeDxt9MmDJ+7
            1iXNJwQycVrSDm2et9Zdk3uHwWS3sJXO+ylG2vW2+NRI8GTZETDvtvoQKBgQC5ys
            X+wtjEp46ISpyDofuyGVeasEv4D8Fr+WcB+UiRqpxNH1sRXcaR/sF6wqAacLUZEO
            qZG38fC2yIgkPUe72ZHGZRxzb7HGBku/MwzVWqqHVE28A3q2o3uQNom4ezmB0H8i
            TH+APIUjQDLtnYh6OZ+2M8/HM0GWKWIJb4oNgY3wKBgBDG79Pu7s79f8h5jZdJkn
            KcglFd6oS+lTY6Q9ad4xHlI9z2sr2KLB/WtOLdqDGRUpnQXVAk2gi/MIvNk2hI31
            Hbs5HGJgpW6tLWxZGY69i40jw6hhsdMD3Nax2GTy15Q3mze6GjmVdri9sG+tH7cj
            kHJTIaT8bP4ds3RxbDidtp
        """
    }
}

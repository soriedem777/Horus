package com.druk.lmplayground.consorcio

/**
 * Tabelas dos grupos (parcelas já incluem taxa de administração, seguro e fundo de reserva).
 * Transcritas das tabelas enviadas. Confira antes de usar; para atualizar, edite aqui.
 */
object ConsorcioGrupos {

    private fun carta(
        codigo: String,
        descricao: String,
        credito: Double,
        vararg parcelas: Pair<Int, Double>,
    ) = Carta(codigo, descricao, credito, parcelas.toMap())

    val padrao: List<Grupo> = listOf(
        Grupo(
            numero = "6907",
            tipo = "auto",
            cartas = listOf(
                carta("A655", "CRÉDITO AUTO 83", 200000.0, 50 to 5071.0, 70 to 3677.0, 90 to 2976.0, 120 to 2280.0),
                carta("A654", "CRÉDITO AUTO 82", 194000.0, 50 to 4919.0, 70 to 3567.0, 90 to 2886.0, 120 to 2211.0),
                carta("A653", "CRÉDITO AUTO 81", 182000.0, 50 to 4615.0, 70 to 3346.0, 90 to 2708.0, 120 to 2075.0),
                carta("A609", "CRÉDITO AUTO 37", 174000.0, 50 to 4412.0, 70 to 3199.0, 90 to 2589.0, 120 to 1983.0),
                carta("A608", "CRÉDITO AUTO 36", 168000.0, 50 to 4260.0, 70 to 3089.0, 90 to 2500.0, 120 to 1915.0),
                carta("A607", "CRÉDITO AUTO 35", 154000.0, 50 to 3905.0, 70 to 2832.0, 90 to 2291.0, 120 to 1755.0),
                carta("A606", "CRÉDITO AUTO 34", 140000.0, 50 to 3550.0, 70 to 2574.0, 90 to 2083.0, 120 to 1596.0),
                carta("A605", "CRÉDITO AUTO 33", 126000.0, 50 to 3195.0, 70 to 2317.0, 90 to 1875.0, 120 to 1436.0),
                carta("A604", "CRÉDITO AUTO 32", 112000.0, 50 to 2840.0, 70 to 2059.0, 90 to 1667.0, 120 to 1277.0),
                carta("A646", "CRÉDITO AUTO 74", 100000.0, 50 to 2536.0, 70 to 1839.0, 90 to 1488.0, 120 to 1140.0),
            ),
        ),
        Grupo(
            numero = "6908",
            tipo = "auto",
            cartas = listOf(
                carta("A629", "CRÉDITO AUTO 57", 80000.0, 80 to 1296.42),
                carta("A625", "CRÉDITO AUTO 53", 64000.0, 80 to 1037.14),
                carta("A624", "CRÉDITO AUTO 52", 58000.0, 80 to 939.91),
                carta("A623", "CRÉDITO AUTO 51", 48000.0, 80 to 777.85),
            ),
        ),
        Grupo(
            numero = "6909",
            tipo = "auto",
            cartas = listOf(
                carta("6238", "CRÉDITO AUTO 27", 48000.0, 50 to 1218.0, 60 to 1022.0, 70 to 883.0, 80 to 797.0),
                carta("6239", "CRÉDITO AUTO 26", 44000.0, 50 to 1116.0, 60 to 937.0, 70 to 809.0, 80 to 731.0),
                carta("6240", "CRÉDITO AUTO 25", 40000.0, 50 to 1015.0, 60 to 852.0, 70 to 736.0, 80 to 665.0),
                carta("6241", "CRÉDITO AUTO 24", 36000.0, 50 to 913.0, 60 to 767.0, 70 to 662.0, 80 to 598.0),
                carta("6242", "CRÉDITO AUTO 23", 32000.0, 50 to 812.0, 60 to 682.0, 70 to 589.0, 80 to 532.0),
                carta("6243", "CRÉDITO AUTO 22", 28000.0, 50 to 710.0, 60 to 597.0, 70 to 515.0, 80 to 465.0),
                carta("6244", "CRÉDITO AUTO 21", 24000.0, 50 to 609.0, 60 to 511.0, 70 to 442.0, 80 to 399.0),
            ),
        ),
        Grupo(
            numero = "6910",
            tipo = "auto",
            cartas = listOf(
                carta("A638", "CRÉDITO AUTO 66", 48000.0, 36 to 1673.0, 50 to 1218.0, 60 to 1022.0, 70 to 883.0, 80 to 797.0),
                carta("A637", "CRÉDITO AUTO 65", 44000.0, 36 to 1534.0, 50 to 1116.0, 60 to 937.0, 70 to 809.0, 80 to 731.0),
                carta("A636", "CRÉDITO AUTO 64", 40000.0, 36 to 1394.0, 50 to 1015.0, 60 to 852.0, 70 to 736.0, 80 to 665.0),
                carta("A635", "CRÉDITO AUTO 63", 38000.0, 36 to 1325.0, 50 to 964.0, 60 to 809.0, 70 to 699.0, 80 to 631.0),
                carta("A634", "CRÉDITO AUTO 62", 34000.0, 36 to 1185.0, 50 to 863.0, 60 to 724.0, 70 to 626.0, 80 to 565.0),
            ),
        ),
        Grupo(
            numero = "6911",
            tipo = "auto",
            cartas = listOf(
                carta("A629", "CRÉDITO AUTO 57", 80000.0, 50 to 2029.0, 60 to 1704.0, 70 to 1471.0, 80 to 1329.0),
                carta("A601", "CRÉDITO AUTO 29", 70000.0, 50 to 1775.0, 60 to 1491.0, 70 to 1287.0, 80 to 1163.0),
                carta("A630", "CRÉDITO AUTO 58", 60000.0, 50 to 1522.0, 60 to 1278.0, 70 to 1104.0, 80 to 997.0),
                carta("A639", "CRÉDITO AUTO 67", 50000.0, 50 to 1268.0, 60 to 1065.0, 70 to 920.0, 80 to 831.0),
                carta("A652", "CRÉDITO AUTO 80", 45000.0, 50 to 1141.0, 60 to 958.0, 70 to 828.0, 80 to 748.0),
                carta("A636", "CRÉDITO AUTO 64", 40000.0, 50 to 1015.0, 60 to 852.0, 70 to 736.0, 80 to 665.0),
            ),
        ),
        Grupo(
            numero = "7750",
            tipo = "moto",
            embutidoMaximo = 0.20,
            proprioMaximo = 0.30,
            cartas = listOf(
                carta("M7732", "CRÉDITO MOTO 32", 32000.0, 50 to 820.0, 70 to 597.0),
                carta("M7728", "CRÉDITO MOTO 28", 28000.0, 50 to 717.0, 70 to 522.0),
                carta("M7722", "CRÉDITO MOTO 22", 22000.0, 50 to 564.0, 70 to 410.0),
                carta("M7721", "CRÉDITO MOTO 21", 21000.0, 50 to 538.0, 70 to 392.0),
                carta("M7720", "CRÉDITO MOTO 20", 20000.0, 50 to 512.0, 70 to 373.0),
                carta("M7719", "CRÉDITO MOTO 19", 19000.0, 50 to 487.0, 70 to 354.0),
                carta("M7718", "CRÉDITO MOTO 18", 18000.0, 50 to 461.0, 70 to 336.0),
                carta("M7717", "CRÉDITO MOTO 17", 17000.0, 50 to 436.0, 70 to 317.0),
                carta("M7716", "CRÉDITO MOTO 16", 16000.0, 50 to 410.0, 70 to 299.0),
            ),
        ),
        Grupo(
            numero = "7759",
            tipo = "moto",
            cartas = listOf(
                carta("M7730", "CRÉDITO MOTO 30", 30000.0, 36 to 1055.0, 50 to 770.0, 70 to 560.0),
                carta("M7729", "CRÉDITO MOTO 29", 29000.0, 36 to 1020.0, 50 to 744.0, 70 to 542.0),
                carta("M7728", "CRÉDITO MOTO 28", 28000.0, 36 to 985.0, 50 to 718.0, 70 to 523.0),
                carta("M7727", "CRÉDITO MOTO 27", 27000.0, 36 to 949.0, 50 to 693.0, 70 to 504.0),
                carta("M7726", "CRÉDITO MOTO 26", 26000.0, 36 to 914.0, 50 to 667.0, 70 to 486.0),
                carta("M7725", "CRÉDITO MOTO 25", 25000.0, 36 to 879.0, 50 to 641.0, 70 to 467.0),
                carta("M7724", "CRÉDITO MOTO 24", 24000.0, 36 to 844.0, 50 to 616.0, 70 to 448.0),
                carta("M7723", "CRÉDITO MOTO 23", 23000.0, 36 to 809.0, 50 to 590.0, 70 to 430.0),
                carta("M7722", "CRÉDITO MOTO 22", 22000.0, 36 to 774.0, 50 to 565.0, 70 to 411.0),
                carta("M7721", "CRÉDITO MOTO 21", 21000.0, 36 to 739.0, 50 to 539.0, 70 to 392.0),
                carta("M7720", "CRÉDITO MOTO 20", 20000.0, 36 to 703.0, 50 to 513.0, 70 to 374.0),
            ),
        ),
        Grupo(
            numero = "0707",
            tipo = "imovel",
            cartas = listOf(
                carta("I752", "CRÉDITO IMÓVEL 52", 240000.0, 150 to 2210.0, 180 to 1866.0, 220 to 1553.0),
                carta("I749", "CRÉDITO IMÓVEL 49", 200000.0, 150 to 1842.0, 180 to 1555.0, 220 to 1294.0),
                carta("I747", "CRÉDITO IMÓVEL 47", 150000.0, 150 to 1381.0, 180 to 1166.0, 220 to 971.0),
            ),
        ),
        Grupo(
            numero = "0714",
            tipo = "imovel",
            cartas = listOf(
                carta("I761", "CRÉDITO IMÓVEL 61", 600000.0, 150 to 5610.0, 180 to 4737.0, 220 to 3943.0),
                carta("I760", "CRÉDITO IMÓVEL 60", 550000.0, 150 to 5142.0, 180 to 4342.0, 220 to 3614.0),
                carta("I759", "CRÉDITO IMÓVEL 59", 500000.0, 150 to 4675.0, 180 to 3947.0, 220 to 3286.0),
                carta("I758", "CRÉDITO IMÓVEL 58", 450000.0, 150 to 4208.0, 180 to 3553.0, 220 to 2957.0),
                carta("I757", "CRÉDITO IMÓVEL 57", 400000.0, 150 to 3740.0, 180 to 3158.0, 220 to 2629.0),
                carta("I756", "CRÉDITO IMÓVEL 56", 350000.0, 150 to 3273.0, 180 to 2763.0, 220 to 2300.0),
                carta("I755", "CRÉDITO IMÓVEL 55", 300000.0, 150 to 2805.0, 180 to 2369.0, 220 to 1972.0),
            ),
        ),
    )
}

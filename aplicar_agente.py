import pathlib, sys

raiz = pathlib.Path("android/app/src/main")
if not raiz.exists():
    sys.exit("ERRO: rode este comando dentro da pasta do repositório Horus.")

# 1) registra a nova tela no mapa de navegação
nav = raiz / "res/navigation/mobile_navigation.xml"
s = nav.read_text(encoding="utf-8")
if "nav_agent" not in s:
    novo = (
        '    <fragment\n'
        '        android:id="@+id/nav_agent"\n'
        '        android:name="com.druk.lmplayground.consorcio.AgenteFragment"\n'
        '        android:label="Agente IA" />\n\n'
        '</navigation>'
    )
    assert s.count("</navigation>") == 1, "mapa de navegação inesperado"
    s = s.replace("</navigation>", novo)
    nav.write_text(s, encoding="utf-8")
    print("OK  mapa de navegação")
else:
    print("ja estava: mapa de navegação")

# 2) botão "Agente IA" no menu lateral de conversas
gav = raiz / "java/com/druk/lmplayground/conversation/SessionListDrawer.kt"
s = gav.read_text(encoding="utf-8")
if "nav_agent" not in s:
    ancora = "                IconButton(onClick = onSettingsClicked) {"
    assert s.count(ancora) == 1, "menu lateral inesperado"
    botao = (
        "                val agenteView = LocalView.current\n"
        "                TextButton(onClick = {\n"
        "                    try {\n"
        "                        Navigation.findNavController(agenteView).navigate(R.id.nav_agent)\n"
        "                    } catch (_: Exception) {\n"
        "                    }\n"
        "                }) {\n"
        '                    Text("Agente IA")\n'
        "                }\n"
    )
    s = s.replace(ancora, botao + ancora)
    ref = "import com.druk.lmplayground.R\n"
    assert ref in s, "import de referencia nao achado"
    for imp in (
        "androidx.compose.ui.platform.LocalView",
        "androidx.navigation.Navigation",
        "androidx.compose.material3.TextButton",
    ):
        linha = "import " + imp + "\n"
        if linha not in s:
            s = s.replace(ref, ref + linha, 1)
    gav.write_text(s, encoding="utf-8")
    print("OK  menu lateral")
else:
    print("ja estava: menu lateral")
print("PRONTO")

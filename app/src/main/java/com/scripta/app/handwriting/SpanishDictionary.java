package com.scripta.app.handwriting;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Compact offline Spanish + English lexicon for real-time handwriting word suggestion
 * and fuzzy correction (handles Spanish accents á/é/í/ó/ú/ñ and common handwriting confusions).
 */
public class SpanishDictionary {

    private final List<String> words = new ArrayList<>();
    private final Set<String> exactSet = new HashSet<>();
    private final Map<String, String> accentlessToAccented = new HashMap<>();

    public SpanishDictionary() {
        String corpus =
                "a al algo algún alguna algunas alguno algunos allá allí ante antes año años aquí así aún aunque "
                + "bajo bien buena buenas bueno buenos buscar "
                + "cada casi caso capítulo capítulos cerca claro cómo como con conocer contra cosa cosas crear cual cuál cuando cuándo cuanto cuánto "
                + "dar de deber decir del desde después día días digo dice dicen donde dónde dos durante "
                + "e ejemplo el él ella ellas ello ellos en encontrar entre era eran eres es esa esas ese eso esos esta está están estás estas este esto estos estar estoy estudio estudiar escribo escribe escribí escribiendo "
                + "fácil falta fecha fin forma frase frases fue fueron "
                + "general gente gran grande grupo guía gusta gustaría "
                + "haber había hace hacen hacer hacia hago han hasta hay hecho historia hola hombre hora horas hoy "
                + "idea ideas igual importante información inicio instante ir "
                + "jamás junto juntos "
                + "la lado lápiz las le lectura leer leo leí letra letras ley libro libros línea líneas lista lo los luego lugar "
                + "más mano manera mapa marcador marcadores mayor me medio mejor menos mes meses mesa mi mí mientras mil mismo moda modo momento mucha muchas mucho muchos mundo muy "
                + "nada nadie necesidad necesario ni ningún ninguna ninguno niño niña no noche noches nombre nos nosotros nota notas nuevo nueva nuevos nuevas número números nunca "
                + "o objetivo obra oír ojo ojos olvidar orden otra otras otro otros "
                + "página páginas país palabra palabras papel para parecer parte partir pasar paso paz pedir pensar pequeño pequeña pero persona personas poco poder puedo puedes puede pueden poner pongo puso por porque porqué posible primero primera principio problema proceso proyecto prueba pues punto puntos "
                + "que qué quedar querer quiero quieres quiere quien quién quizá quizás "
                + "rápido razón realidad recordar regla relación renglón resumen resultado revisar "
                + "saber sé sabes sabe sacar salir salud se sea según segundo seis semana siempre siendo siete sin sino sistema sitio sobre social solo sólo sombra somos son soy su subrayado subrayar suficiente suma sus "
                + "tablet tal también tampoco tan tanto tarde tardes tarea teclado tema temas tener tengo tienes tiene tienen teoría tercer tercera término texto textos tiempo tipo toda todas todavía todo todos tomar trabajo traer tras tres tu tú tus "
                + "último última un una unas uno unos usar uso útil "
                + "va valor vamos van varios vas veces ver veo verdad verso vez vida viejo vista vivir volver voy voz "
                + "y ya yo "
                + "acerca actividad acuerdo además adentro afuera ahora aire alcanzar alegría alemán alumno ambiente amigo amor análisis animal anotar anterior aprender apunte apuntes árbol archivo archivos área arte artículo asunto atención autor ayuda ayudar azul "
                + "base beber biblioteca blanco bloque boca borrar bosque brazo breve "
                + "cabeza café calle calor cambiar cambio camino campo canción cantidad capaz cara carácter carpeta carta casa causa centro cerrar cielo ciencia cierto cinco cine cita citar ciudad clase clave clima código colegio color comenzar comer comida cómo compañía completar comprar comprender común concepto concluir condición construir contar contenido contexto continuar copia copiar corazón correcto correo corto crecer cuadro cuaderno cualidad cualquier cuarto cuatro cubrir cuenta cuerpo cuestión cuidar cultura curso "
                + "dato datos debajo decidir decisión dedo dejar delante demás demostrar dentro derecha derecho desarrollo descubrir deseo despacio despertar destino detalle detener devolver dibujo dibujar diccionario diferente difícil dinero dirección directo dirigir diseño distinto documento documentos dolor domingo dormir duda dudar dulce "
                + "economía edad edición editar educación efecto ejercicio elemento elegir empezar empresa enérgico enero enfermedad enlace enorme enseñar entender entonces entrada entrar enviar época equipo error escala escena escribir escritura escuchar escuela espacio español especial especie esperar espíritu esquema esquina establecer estado estar estilo estrella estructura estudiante estudiar etapa evaluar evento evidente evitar exacto examen excelente excepto éxito experiencia explicar explorar exportar expresar extensión exterior "
                + "fábrica factor familia famoso favor febrero fecha feliz fenómeno figura fila final finalmente firmar física flor fondo formar fórmula foto fotografía frecuencia frente frío fuente fuera fuerte fuerza función funcionar futuro "
                + "ganar garantizar gasto gato generar gesto girar global gobierno golpe gracia gracias grado gráfico gramo gris guardar guerra gustar gusto "
                + "habitar hablar hallar hambre hecho herramienta hermano hermoso hielo hijo hilo hoja hojas hombro honesto horizonte hospital hotel humano húmedo "
                + "identidad idioma iglesia imagen imágenes imaginar impedir implementar importar imposible imprimir incluir incluso indicar índice individuo industria infancia infinito influir informar informe ingeniería ingenio inglés iniciar iniciativa inmediato inmenso innovar inquieto insertar instalar instrumento integrar inteligente intentar interés interesante interior interno interpretar introducir inútil invierno investigar invitar isla izquierda "
                + "jardín jefe joven jueves jugar juego juicio julio junio justicia justo "
                + "kilo kilómetro "
                + "laboratorio lago lágrima lana lanzar largo lástima lateral lavar lección leche lector lectura legal lejano lejos lengua lenguaje lento león levantar libertad libre librería licencia líder ligero límite limpiar limpio línea líquido lista listo literatura llamar llegada llegar llenar lleno llevar llorar lluvia local lograr loma longitud lote lucha luego lugar luna lunes luz "
                + "madera madre maestro mágico magnitud maíz mal malo mamá mañana mandar manejar manga mano mantener manual manzana mapa máquina mar maravilla marca marcar marco marea margen marzo masa máscara matemática materia material máximo mayo mayoría mecánico media medicina medida medio medir mejor mejora memoria mencionar menor mensaje mente mentira menú mercado merecer mérito mes mesa meta metal método metro mezcla mezclar miedo miel miembro mientras milagro militar millón mínimo minuto mirar misa misión mismo mitad mito modelo moderno modo módulo mojar molde molestar momento moneda montaña montón moral morir mostrar motivo motor mover movimiento mucho mudanza mueble muerte muestra mujer múltiple mundo municipio muro música músico muy "
                + "nacer nación nacional nada nadar nadie naranja nariz narrar natural naturaleza navegar necesario necesidad negar negocio negro nervio neto neutro nevar niebla nieto nieve ningún niño nivel no noble noche nodo nogal nombre norma normal norte nos nota notable notar noticia novela noviembre nube núcleo nudo nuestra nuestro nueva nueve nuevo nuez nulo número nunca nutrir "
                + "obedecer objeto obligación obra obrero observar obstáculo obtener ocasión occidente océano ocho octubre ocultar ocupar ocurrir oeste ofrecer oído oír ojo ola olor olvidar olvido onda once opción operar opinión oponer oportuno opuesto oración orden ordenar oreja órgano orgullo origen original orilla oro orquesta oscuro oso otoño otorgar otra otro oveja óxido oxígeno "
                + "paciencia paciente padre pagar página pago país paisaje pájaro palabra palacio pálido palma palo paloma pan pantalla pantalón pañuelo papá papel paquete par para parada paraguas paralelo parar parcela parcial pared pareja pariente parque párrafo parte participar particular partida partido partir pasado pasaje pasar pasillo paso pasta pastel pastor pata patata patio patria patrón pausa paz pecho pedazo pedir pegar peinar película peligro pelo pena pendiente penetrar pensamiento pensar peña peor pequeño pera percibir perder pérdida perdón perfecto perfil perforar perfume pregunta preguntar peligroso período periodo permanecer permiso permitir pero perro perseguir persona personaje personal perspectiva pertenecer pesar pesca peso pestaña pétalo petición petróleo pez piano picar pico pie piedra piel pierna pieza pila pilar pillar pimiento pincel pintar pintura pinza piña pipa pirámide pisar piso pista pistola pizarra placa placer plan plancha planeta plano planta plantar plástico plata plataforma plátano plato playa plaza plazo pleno pliego plomo pluma plural población pobre poco poder poema poesía poeta polar polémica policía política político polo polvo pomada poner popular por porcentaje porción porque portar porte portero posada poseer posible posición positivo postal poste posterior postura potable potencia potencial pozo práctica practicar prado precio precioso preciso precisar preferir pregunta preguntar premio prenda prensa preocupar preparar presencia presentar presente preservar presidente presión prestar presumir pretender prevenir previo primavera primero primo princesa principal principio prisa prisión privado privar privilegio probable probar problema procedimiento proceso proclamar procurar producir producto profesión profesional profesor profundo programa programar progreso prohibir prójimo promesa prometer promover pronóstico pronto pronunciar propagar propiedad propio proponer proporción propósito prosa proseguir proteger proteína protesta provecho proveer provincia provocar próximo proyectar proyecto prudente prueba puente puerco puerta puerto pues puesto pulgada pulgar pulir pulmón pulpo pulsar pulso puma punta punto puntual puño pupila puro púrpura "
                + "quebrar quedar queja quejarse quemar querer queso quien quieto química químico quince quinientos quitar quizá quizás "
                + "rábano rabia ración radar radical radio raíz rama ramo rana rango rápido raro rasgar rasgo rastro rata ratón raya rayado rayo raza razón reaccionar reacción real realidad realizar realmente reanudar rebajar rebaño rebelde rebote recaer recargar recelo receta recibir reciente recién recinto reclamar recobrar recoger recomendar recompensa reconocer recordar recorrer recortar recreo rectángulo recto recuerdo recuperar recurso red redactar redimir redondo reducir reemplazar referir reflejar reflejo reforma reforzar refugio regalar regalo regar régimen región registrar registro regla regresar regreso regular reina reino reír relación relajar relámpago relato relevo relieve religión reloj rellenar remar remedio remitir remo remoto remover renacer rencor rendir renovar renta reñir reparar repartir repasar repaso repetir repisa replicar reponer reportar reposo representar reproducir república repudio requerir resbalar rescatar reserva reservar resfriado residir residuo resina resistir resolver resonar respaldo respetar respeto respirar responder respuesta resta restar restaurar resto resultado resultar resumen resumir retener retirar reto retomar retornar retraso retrato retroceder reunir revelar revés revisar revisión revista revivir revolcar revolver revuelta rey rezar ribera rico ridículo riego rienda riesgo rígido rigor rima rincón riñón río riqueza risa ritmo rival rizo robar roble robo robot roca rociar rocío rodar rodear rodilla rogar rojo rol rollo romance romano romper roncar ronda rosa rosca rostro rotar roto rótulo rotura rozar rubí rubio rueda ruego rugir ruido ruina rumbo rumor ruptura rural ruta rutina "
                + "sábado sábana saber sabio sabor sabotaje sacar sacerdote saco sacudir sagrado sal sala salario saldo salida salir saliva salmón salón salsa saltar salto salud saludar saludo salvaje salvar salvo sanar sanción sandía sangre sano santo sapo saqueo sardina sargento sarta sartén sastre satélite satisfacer satisfecho saturar sauce sauna savia saxofón saya sazón secar sección seco secretaría secretario secreto sector secuencia secuestro secundaria seda sede seducir segar seguir según segundo seguridad seguro seis selección seleccionar sellar sello selva semana semblante sembrar semejante semen semestre semilla seminario senado sencillo senda sendero seno sensación sensato sensible sentido sentimiento sentir señal señalar seña señor señora señorita separar septiembre sequía ser sereno serie serio sermón serpiente servicio servidor servir sesenta sesión seso seta setenta severo sexo sexto shock si sí siempre sien siendo sierra siesta siete siglo significado significar signo siguiente sílaba silbar silencio silla sillón silo silueta silvestre símbolo simetría similar simpatía simple simplemente simular simultáneo sin sincero sindicato sinfonía singular siniestro sino sinónimo síntesis síntoma sintonía siquiera sirena sirviente sismo sistema sitio situación situar sobar soberano soberbia sobra sobrar sobre sobrino socavar sociable social sociedad socio socorro soda sodio sofá sofocar soga sol solamente solar soldado soldar soledad solemne soler solicitar solicitud sólido solitario solo soltar soltero solución solucionar solvencia sombra sombrero someter sonido sonoro sonreír sonrisa sonar soñar sopa soplar soplete sopor soportar soporte sorber sordo sorprender sorpresa sorteo sospecha sospechar sostener sótano suave suavizar subir súbito subrayar suceder suceso sucio sucursal sudar sudor suegro suelo sueño suerte suficiente sufrir sugerencia sugerir suicidio sujeción sujetar sujeto sulfato suma sumar sumergir suministro sumo superar superficie superficial superior suplicar suponer supremo suprimir supuesto sur surcar surco surgir surtir suspender suspenso suspirar sustancio sustancia sustento sustituir susto susurro sutil suyo "
                + "tabaco taberna tabla tablero tablet tableta tabú taco tacto tajar tal taladro talento talla tallar taller tallo talón tamaño también tambor tamiz tampoco tan tanda tanque tanto tapa tapar tapete tapia tapiz tapón taquilla tardar tarde tardío tarea tarifa tarjeta tarro tarta tartamudo tasa tasar tasca tastar tatuaje taquilla taza tazón te té teatro techo tecla teclado técnica técnico tedio teja tejer tejido tela teléfono telégrafo tema temblar temer temible temor témpano temperamento temperatura tempestad templado templar templo temporada temporal temprano tenaz tendencia tender tenedor tener tenis tenor tensión tenso tentativa tentar tenue teología teorema teoría terapéutico tercer tercero terciopelo terminar término termómetro ternura terraza terremoto terreno terrestre terrible territorio terror tesis tesoro testamento testigo testimonio teta tetera texto textura tez tía tibio tiburón tiempo tienda tienta tierno tierra tieso tigre tijera tilde timbre tímido timón tina tiniebla tino tinta tinte tinto tío típico tipo tira tirar tiritar tiro tirón titán título tiza toalla tobillo tocar tocino todavía todo togar toldo tolerar toma tomar tomate tonel tono tonto topacio topar tope tópico topo toque tórax torbellino torcer tordo torear tormenta tormento tornar torneo torno toro torpe torre torrente torso torta tortuga tos toser tosco tostar total tóxico trabajar trabajo trabar tradición traducir traducción traer tragar tragedia trago traición traidor traje trama tramar trámite tramo trampa trampolín tranca tranquilo transacción transcribir transcurrir transferir transformar tránsito transición transitar transmitir transparente transportar transporte tranvía trapecio trapo traquea tras trascender trasero trasladar traslado trasluz traspasar trastorno tratar trato trauma través travesía travieso trazar trazo trébol trece trecho tregua treinta tren trenza trepar tres triángulo tribu tribunal tributo trigo trillar trino trío tripa triple trípode triste tristeza triunfar triunfo trivial trofeo trompa trompeta tronar tronco trono tropa tropezar tropical trópico trotar trote trozo truco trueno trueque trufa tu tú tubería tubo tuerca tuerto tulipán tumba tumbar tumor tumulto tuna túnel túnica tupido turba turbar turbina turbio turismo turista turno turquesa tutela tutor tuyo "
                + "ubicar ubicación ubre ufano úlcera ulterior último ultra ultraje umbral un una unanimidad uña ungüento único unidad unir universo universidad universitario uno untar uña urbano urbe urdir urgencia urgente urna usar uso usted usual usuario utensilio útil utilidad utilizar utopía uva "
                + "vaca vacación vacaciones vacante vaciar vacío vacuna vacunar vadear vado vagabundo vagar vagón vago vahído vaho vaina vaivén vajilla vale valentía valer valiente válido valija valla valle valor valorar válvula vampiro vanidad vano vapor vaquero vara variar variedad varilla vario varón vasallo vasco vasija vaso vasto vatio vaya vecindad vecino vector vedar vega vegetal vegetar vehículo vehemencia veinte vejez vela velada velar veleta vello veloz vena venado vencer venda vendar vendaval vendedor vender veneno venerar venganza vengar venir venta ventaja ventana ventilar ventisca ventura ver verano verbal verbo verdad verdadero verde verdugo verdura vereda veredicto vergel vergüenza verificar verja verme vernáculo verosímil versátil versión verso vértebra verter vertical vértice vértigo vespertino vestíbulo vestido vestigio vestimenta vestir vestuario veta vetar veterano veterinario veto vez vía viable viaducto viajar viaje viajero vial vianda víbora vibrar vicario vicio vicioso víctima victoria vid vida vídeo vidrio viejo viento vientre viernes viga vigente vigía vigilar vigor vil villa villano vinagre vincular vínculo vindicar vino viña violar violencia violento violeta violín virar virgen viril virtual virtud viruela virus visado visar víscera visible visión visita visitar vislumbrar viso visor víspera vista vistazo visto visual vital vitamina vitrina viuda viudo vivacidad vivaz víveres vivienda vivir vivo vizconde vocablo vocabulario vocación vocal vocear vocero vodka volar volcán volcar voleibol voluntad voluntario volver vómito voraz vos vosotros votar voto voz vuelo vuelta vuestro vulgar vulnerable vulgo "
                + "waterpolo web whisky wifi "
                + "xilófono "
                + "y ya yacer yacimiento yate yegua yema yerno yeso yo yodo yoga yogur yunque yunta "
                + "zafiro zaga zaguán zalamero zamarra zambullir zanca zancada zanco zanja zapa zapatero zapatilla zapato zar zarandear zarpa zarpazo zarza zarzamora zebra zepelín zigzag zinc zócalo zona zoológico zorro zozobra zueco zumbar zumbido zumo zurcir zurdo zurra "
                // Common English words for bilingual notes
                + "the and for with that this from have will your about book books note notes page pages read reading write writing text draw code file list work time good great very more some what when where which while could would should hello world thanks please yes no okay";

        for (String w : corpus.split("\\s+")) {
            String clean = w.trim().toLowerCase(Locale.ROOT);
            if (!clean.isEmpty() && exactSet.add(clean)) {
                words.add(clean);
                String stripped = stripAccents(clean);
                if (!stripped.equals(clean) && !accentlessToAccented.containsKey(stripped)) {
                    accentlessToAccented.put(stripped, clean);
                }
            }
        }
    }

    public boolean contains(String word) {
        if (word == null) return false;
        return exactSet.contains(word.toLowerCase(Locale.ROOT));
    }

    /**
     * Suggests up to maxResults dictionary words closest to rawInput, preserving capitalization.
     */
    public List<String> suggest(String rawInput, int maxResults) {
        if (rawInput == null || rawInput.trim().isEmpty()) return Collections.emptyList();
        String lower = rawInput.toLowerCase(Locale.ROOT);
        boolean allCaps = rawInput.length() > 1 && rawInput.equals(rawInput.toUpperCase(Locale.ROOT));
        boolean titleCase = !allCaps && Character.isUpperCase(rawInput.charAt(0));

        List<ScoredWord> scored = new ArrayList<>();

        // Exact accented match boost
        if (exactSet.contains(lower)) {
            scored.add(new ScoredWord(lower, 0.0f));
        }
        String accentedMatch = accentlessToAccented.get(stripAccents(lower));
        if (accentedMatch != null && !accentedMatch.equals(lower)) {
            scored.add(new ScoredWord(accentedMatch, 0.15f));
        }

        int len = lower.length();
        float maxAllowed = len <= 3 ? 1.2f : (len <= 6 ? 2.1f : 2.8f);

        for (String candidate : words) {
            if (Math.abs(candidate.length() - len) > 2) continue;
            if (candidate.equals(lower)) continue;
            float dist = weightedEditDistance(lower, candidate);
            if (dist <= maxAllowed) {
                scored.add(new ScoredWord(candidate, dist));
            }
        }

        Collections.sort(scored, Comparator.comparingDouble(sw -> sw.score));
        List<String> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ScoredWord sw : scored) {
            String formatted = applyCase(sw.word, titleCase, allCaps);
            if (seen.add(formatted)) {
                result.add(formatted);
                if (result.size() >= maxResults) break;
            }
        }
        return result;
    }

    private static String applyCase(String word, boolean titleCase, boolean allCaps) {
        if (word.isEmpty()) return word;
        if (allCaps) return word.toUpperCase(Locale.ROOT);
        if (titleCase) return Character.toUpperCase(word.charAt(0)) + word.substring(1);
        return word;
    }

    private static float weightedEditDistance(String a, String b) {
        int n = a.length();
        int m = b.length();
        float[][] dp = new float[n + 1][m + 1];
        for (int i = 0; i <= n; i++) dp[i][0] = i;
        for (int j = 0; j <= m; j++) dp[0][j] = j;

        for (int i = 1; i <= n; i++) {
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= m; j++) {
                char cb = b.charAt(j - 1);
                float cost;
                if (ca == cb) {
                    cost = 0f;
                } else if (stripAccentChar(ca) == stripAccentChar(cb)) {
                    cost = 0.18f; // Accent mismatch is cheap
                } else if (areVisuallySimilar(ca, cb)) {
                    cost = 0.45f; // Common handwriting confusion (l/i/1, o/a/0, n/u/m, c/e)
                } else {
                    cost = 1.0f;
                }
                dp[i][j] = Math.min(
                        Math.min(dp[i - 1][j] + 1f, dp[i][j - 1] + 1f),
                        dp[i - 1][j - 1] + cost);
            }
        }
        return dp[n][m];
    }

    private static boolean areVisuallySimilar(char a, char b) {
        String[] groups = {"li1jt", "oa0ce", "numh", "uvwy", "sz25", "bdpq", "gq9", "rk", "ft"};
        for (String g : groups) {
            if (g.indexOf(a) >= 0 && g.indexOf(b) >= 0) return true;
        }
        return false;
    }

    public static String stripAccents(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            sb.append(stripAccentChar(s.charAt(i)));
        }
        return sb.toString();
    }

    private static char stripAccentChar(char c) {
        switch (c) {
            case 'á': return 'a';
            case 'é': return 'e';
            case 'í': return 'i';
            case 'ó': return 'o';
            case 'ú': case 'ü': return 'u';
            case 'ñ': return 'n';
            default: return c;
        }
    }

    private static class ScoredWord {
        final String word;
        final float score;

        ScoredWord(String word, float score) {
            this.word = word;
            this.score = score;
        }
    }
}

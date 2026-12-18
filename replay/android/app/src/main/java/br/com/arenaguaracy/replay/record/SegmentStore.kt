package br.com.arenaguaracy.replay.record

import java.io.File

/** Um pedaço gravado da câmera (~2 s). */
class Segment(val file: File, val startMs: Long) {
    @Volatile var endMs: Long = startMs
    @Volatile var closed = false
    /** Quantos lances estão usando este pedaço (protegido pelo dono do pedaço). */
    var locks = 0
}

/** O que a montagem de lances precisa do gravador. */
interface SegmentStore {
    /** Já existe pedaço fechado que chega até [ms]? */
    fun hasClosedUntil(ms: Long): Boolean
    /** Fecha o pedaço atual se ele já cobre [ms] (para não esperar o próximo quadro-chave). */
    fun forceCloseIfCovers(ms: Long)
    /** Pedaços que cobrem [from, to], travados contra apagamento até [unlock]. */
    fun lock(from: Long, to: Long): List<Segment>
    fun unlock(list: List<Segment>)
}

package app.qiwi.q2.android.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Conjunto único de ícones do QIWI: Material Icons Rounded (ativos/ações) e Outlined (navegação
 * inativa), do pacote material-icons-extended — consistente e profissional. O R8 remove os não usados.
 * A API `QiwiIcons.X` continua a mesma para os chamadores.
 */
object QiwiIcons {
    val Pause: ImageVector get() = Icons.Rounded.Pause
    val Play: ImageVector get() = Icons.Rounded.PlayArrow
    val Stop: ImageVector get() = Icons.Rounded.Stop
    val Download: ImageVector get() = Icons.Rounded.Download
    /** Carretel visto de frente (disco com miolo). */
    val Spool: ImageVector get() = DomainIcons.Spool

    // Domínio de impressão 3D: vetores próprios (DomainIcons), traço 2 dp com pontas arredondadas.
    val Nozzle: ImageVector get() = DomainIcons.Nozzle
    val Bed: ImageVector get() = DomainIcons.Bed
    val Chamber: ImageVector get() = DomainIcons.Chamber

    // Navegação: outlined quando inativo, rounded (cheio) quando ativo
    fun explore(selected: Boolean): ImageVector = if (selected) Icons.Rounded.Explore else Icons.Outlined.Explore
    fun devices(selected: Boolean): ImageVector = DomainIcons.print3d(selected)
    fun me(selected: Boolean): ImageVector = if (selected) Icons.Rounded.AccountCircle else Icons.Outlined.AccountCircle
}

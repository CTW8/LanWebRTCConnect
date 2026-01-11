package com.crazyworks.webrtctest

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView

class PeerAdapter(
    private val onPeerClick: (PeerDiscoveryManager.PeerInfo) -> Unit
) : ListAdapter<PeerDiscoveryManager.PeerInfo, PeerAdapter.PeerViewHolder>(PeerDiffCallback()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PeerViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_peer, parent, false)
        return PeerViewHolder(view, onPeerClick)
    }

    override fun onBindViewHolder(holder: PeerViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class PeerViewHolder(
        itemView: View,
        private val onPeerClick: (PeerDiscoveryManager.PeerInfo) -> Unit
    ) : RecyclerView.ViewHolder(itemView) {
        
        private val nameText: TextView = itemView.findViewById(R.id.peerNameText)
        private val infoText: TextView = itemView.findViewById(R.id.peerInfoText)

        fun bind(peer: PeerDiscoveryManager.PeerInfo) {
            nameText.text = peer.name
            
            val capsText = peer.capabilities.joinToString(", ")
            infoText.text = "${peer.ipAddress} • $capsText"
            
            itemView.setOnClickListener {
                onPeerClick(peer)
            }
        }
    }

    private class PeerDiffCallback : DiffUtil.ItemCallback<PeerDiscoveryManager.PeerInfo>() {
        override fun areItemsTheSame(
            oldItem: PeerDiscoveryManager.PeerInfo,
            newItem: PeerDiscoveryManager.PeerInfo
        ): Boolean {
            return oldItem.nodeId == newItem.nodeId
        }

        override fun areContentsTheSame(
            oldItem: PeerDiscoveryManager.PeerInfo,
            newItem: PeerDiscoveryManager.PeerInfo
        ): Boolean {
            return oldItem == newItem
        }
    }
}

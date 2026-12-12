package com.example.data.remote

import android.content.Context
import com.example.R
import com.example.data.local.CustomAnalysisEntity
import com.example.data.local.DailyTipEntity
import com.example.data.local.SlipPickEntity
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class FirestoreSyncRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    fun observeTrackedTips(userId: String): Flow<List<FirestoreTrackedTip>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user changed; refusing cross-user read." }
        val path = "users/$uid/tracked_tips"
        emitAll(
            db.collection("users").document(uid).collection("tracked_tips")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FirestoreTrackedTip::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    handleFlowStreamError(error, OperationType.LIST, path, uid)
                }
        )
    }

    fun observeSlipPicks(userId: String): Flow<List<FirestoreSlipPick>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user changed; refusing cross-user read." }
        val path = "users/$uid/slip_picks"
        emitAll(
            db.collection("users").document(uid).collection("slip_picks")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FirestoreSlipPick::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    handleFlowStreamError(error, OperationType.LIST, path, uid)
                }
        )
    }

    fun observeCustomAnalyses(userId: String): Flow<List<FirestoreCustomAnalysis>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user changed; refusing cross-user read." }
        val path = "users/$uid/custom_analyses"
        emitAll(
            db.collection("users").document(uid).collection("custom_analyses")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FirestoreCustomAnalysis::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    handleFlowStreamError(error, OperationType.LIST, path, uid)
                }
        )
    }

    suspend fun upsertTrackedTip(tip: DailyTipEntity): Result<Unit> {
        val docId = sanitizeFirestoreDocId(tip.id)
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tracked_tips/$docId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("tracked_tips").document(docId)
            docPath = docRef.path
            val snapshot = docRef.get().await()
            if (snapshot.exists()) {
                docRef.update(tip.toFirestoreUpdateMap()).await()
            } else {
                docRef.set(tip.toFirestoreCreateMap(uid)).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteTrackedTip(tipId: String): Result<Unit> {
        val docId = sanitizeFirestoreDocId(tipId)
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tracked_tips/$docId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("tracked_tips").document(docId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun setSlipPick(pick: SlipPickEntity): Result<Unit> {
        val docId = sanitizeFirestoreDocId(pick.tipId)
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/slip_picks/$docId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("slip_picks").document(docId)
            docPath = docRef.path
            val snapshot = docRef.get().await()
            if (snapshot.exists()) {
                docRef.update(pick.toFirestoreUpdateMap()).await()
            } else {
                docRef.set(pick.toFirestoreCreateMap(uid)).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteSlipPick(tipId: String): Result<Unit> {
        val docId = sanitizeFirestoreDocId(tipId)
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/slip_picks/$docId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("slip_picks").document(docId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun clearSlip(): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/slip_picks"
        return try {
            val uid = requireUserId()
            val colRef = db.collection("users").document(uid).collection("slip_picks")
            path = colRef.path
            val docs = colRef.get().await().documents
            if (docs.isNotEmpty()) {
                val batch = db.batch()
                docs.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun saveCustomAnalysis(analysis: CustomAnalysisEntity, docId: String): Result<Unit> {
        val safeId = sanitizeFirestoreDocId(docId)
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/custom_analyses/$safeId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("custom_analyses").document(safeId)
            docPath = docRef.path
            docRef.set(analysis.toFirestoreCreateMap(uid)).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteCustomAnalysis(docId: String): Result<Unit> {
        val safeId = sanitizeFirestoreDocId(docId)
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/custom_analyses/$safeId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("custom_analyses").document(safeId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun clearCustomAnalyses(): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/custom_analyses"
        return try {
            val uid = requireUserId()
            val colRef = db.collection("users").document(uid).collection("custom_analyses")
            path = colRef.path
            val docs = colRef.get().await().documents
            if (docs.isNotEmpty()) {
                val batch = db.batch()
                docs.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    private fun handleFlowStreamError(
        error: Throwable,
        operationType: OperationType,
        path: String,
        uid: String
    ): Nothing {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
        throw error
    }
}

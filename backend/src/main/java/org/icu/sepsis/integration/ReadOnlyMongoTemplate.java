package org.icu.sepsis.integration;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Set;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;

/**
 * Write-blocking wrapper for hospital source templates (SmartCare / DataCenter).
 *
 * <p>Defense in depth on top of a read-only Mongo account: every template write method and every
 * collection/database write reached via {@code getCollection}/{@code getDb} throws {@link
 * UnsupportedOperationException}. Reads (find/count/aggregate/distinct/ping) pass through.
 */
public class ReadOnlyMongoTemplate extends MongoTemplate {
  private final String label;

  public ReadOnlyMongoTemplate(
      com.mongodb.client.MongoClient client, String database, String label) {
    super(new SimpleMongoClientDatabaseFactory(client, database));
    this.label = label;
  }

  private UnsupportedOperationException denied(String op) {
    return new UnsupportedOperationException(
        label + " source is read-only; write operation blocked: " + op);
  }

  @Override
  public MongoCollection<Document> getCollection(String collectionName) {
    return readOnlyCollection(super.getCollection(collectionName));
  }

  @Override
  public MongoDatabase getDb() {
    return readOnlyDatabase(super.getDb());
  }

  // ---- template-level writes ----
  @Override public <T> T insert(T o) { throw denied("insert"); }
  @Override public <T> T insert(T o, String c) { throw denied("insert"); }
  @Override public <T> java.util.Collection<T> insertAll(java.util.Collection<? extends T> l) { throw denied("insertAll"); }
  @Override public <T> java.util.Collection<T> insert(java.util.Collection<? extends T> l, Class<?> e) { throw denied("insert"); }
  @Override public <T> java.util.Collection<T> insert(java.util.Collection<? extends T> l, String c) { throw denied("insert"); }
  @Override public <T> org.springframework.data.mongodb.core.ExecutableInsertOperation.ExecutableInsert<T> insert(Class<T> e) { throw denied("insert"); }
  @Override public <T> T save(T o) { throw denied("save"); }
  @Override public <T> T save(T o, String c) { throw denied("save"); }
  @Override public <T> org.springframework.data.mongodb.core.ExecutableUpdateOperation.ExecutableUpdate<T> update(Class<T> e) { throw denied("update"); }
  @Override public <T> org.springframework.data.mongodb.core.ExecutableRemoveOperation.ExecutableRemove<T> remove(Class<T> e) { throw denied("remove"); }
  @Override public com.mongodb.client.result.UpdateResult upsert(org.springframework.data.mongodb.core.query.Query q, org.springframework.data.mongodb.core.query.UpdateDefinition u, Class<?> c) { throw denied("upsert"); }
  @Override public com.mongodb.client.result.UpdateResult upsert(org.springframework.data.mongodb.core.query.Query q, org.springframework.data.mongodb.core.query.UpdateDefinition u, String c) { throw denied("upsert"); }
  @Override public com.mongodb.client.result.UpdateResult upsert(org.springframework.data.mongodb.core.query.Query q, org.springframework.data.mongodb.core.query.UpdateDefinition u, Class<?> c, String coll) { throw denied("upsert"); }
  @Override public com.mongodb.client.result.UpdateResult updateFirst(org.springframework.data.mongodb.core.query.Query q, org.springframework.data.mongodb.core.query.UpdateDefinition u, Class<?> c) { throw denied("updateFirst"); }
  @Override public com.mongodb.client.result.UpdateResult updateFirst(org.springframework.data.mongodb.core.query.Query q, org.springframework.data.mongodb.core.query.UpdateDefinition u, String c) { throw denied("updateFirst"); }
  @Override public com.mongodb.client.result.UpdateResult updateFirst(org.springframework.data.mongodb.core.query.Query q, org.springframework.data.mongodb.core.query.UpdateDefinition u, Class<?> c, String coll) { throw denied("updateFirst"); }
  @Override public com.mongodb.client.result.UpdateResult updateMulti(org.springframework.data.mongodb.core.query.Query q, org.springframework.data.mongodb.core.query.UpdateDefinition u, Class<?> c) { throw denied("updateMulti"); }
  @Override public com.mongodb.client.result.UpdateResult updateMulti(org.springframework.data.mongodb.core.query.Query q, org.springframework.data.mongodb.core.query.UpdateDefinition u, String c) { throw denied("updateMulti"); }
  @Override public com.mongodb.client.result.UpdateResult updateMulti(org.springframework.data.mongodb.core.query.Query q, org.springframework.data.mongodb.core.query.UpdateDefinition u, Class<?> c, String coll) { throw denied("updateMulti"); }
  @Override public com.mongodb.client.result.DeleteResult remove(Object o) { throw denied("remove"); }
  @Override public com.mongodb.client.result.DeleteResult remove(Object o, String c) { throw denied("remove"); }
  @Override public com.mongodb.client.result.DeleteResult remove(org.springframework.data.mongodb.core.query.Query q, Class<?> c) { throw denied("remove"); }
  @Override public com.mongodb.client.result.DeleteResult remove(org.springframework.data.mongodb.core.query.Query q, String c) { throw denied("remove"); }
  @Override public com.mongodb.client.result.DeleteResult remove(org.springframework.data.mongodb.core.query.Query q, Class<?> c, String coll) { throw denied("remove"); }
  @Override public <T> T findAndModify(org.springframework.data.mongodb.core.query.Query q, org.springframework.data.mongodb.core.query.UpdateDefinition u, Class<T> c) { throw denied("findAndModify"); }
  @Override public <T> T findAndModify(org.springframework.data.mongodb.core.query.Query q, org.springframework.data.mongodb.core.query.UpdateDefinition u, Class<T> c, String coll) { throw denied("findAndModify"); }
  @Override public <T> T findAndModify(org.springframework.data.mongodb.core.query.Query q, org.springframework.data.mongodb.core.query.UpdateDefinition u, org.springframework.data.mongodb.core.FindAndModifyOptions o, Class<T> c) { throw denied("findAndModify"); }
  @Override public <T> T findAndModify(org.springframework.data.mongodb.core.query.Query q, org.springframework.data.mongodb.core.query.UpdateDefinition u, org.springframework.data.mongodb.core.FindAndModifyOptions o, Class<T> c, String coll) { throw denied("findAndModify"); }
  @Override public <T> T findAndRemove(org.springframework.data.mongodb.core.query.Query q, Class<T> c) { throw denied("findAndRemove"); }
  @Override public <T> T findAndRemove(org.springframework.data.mongodb.core.query.Query q, Class<T> c, String coll) { throw denied("findAndRemove"); }
  @Override public <S, T> T findAndReplace(org.springframework.data.mongodb.core.query.Query q, S r, org.springframework.data.mongodb.core.FindAndReplaceOptions o, Class<S> e, String coll, Class<T> t) { throw denied("findAndReplace"); }
  @Override public org.springframework.data.mongodb.core.BulkOperations bulkOps(org.springframework.data.mongodb.core.BulkOperations.BulkMode m, Class<?> c) { throw denied("bulkOps"); }
  @Override public org.springframework.data.mongodb.core.BulkOperations bulkOps(org.springframework.data.mongodb.core.BulkOperations.BulkMode m, String c) { throw denied("bulkOps"); }
  @Override public org.springframework.data.mongodb.core.BulkOperations bulkOps(org.springframework.data.mongodb.core.BulkOperations.BulkMode m, Class<?> c, String coll) { throw denied("bulkOps"); }
  @Override public org.springframework.data.mongodb.core.index.IndexOperations indexOps(Class<?> c) { throw denied("indexOps"); }
  @Override public org.springframework.data.mongodb.core.index.IndexOperations indexOps(String c) { throw denied("indexOps"); }
  @Override public org.springframework.data.mongodb.core.index.IndexOperations indexOps(String c, Class<?> e) { throw denied("indexOps"); }
  @Override public <T> MongoCollection<Document> createCollection(Class<T> c) { throw denied("createCollection"); }
  @Override public MongoCollection<Document> createCollection(String c) { throw denied("createCollection"); }
  @Override public <T> MongoCollection<Document> createCollection(Class<T> c, org.springframework.data.mongodb.core.CollectionOptions o) { throw denied("createCollection"); }
  @Override public MongoCollection<Document> createCollection(String c, org.springframework.data.mongodb.core.CollectionOptions o) { throw denied("createCollection"); }
  @Override public <T> void dropCollection(Class<T> c) { throw denied("dropCollection"); }
  @Override public void dropCollection(String c) { throw denied("dropCollection"); }
  @Override public Document executeCommand(String jsonCommand) { throw denied("executeCommand"); }
  @Override public Document executeCommand(Document command) { throw denied("executeCommand"); }
  @Override public Document executeCommand(Document command, com.mongodb.ReadPreference rp) { throw denied("executeCommand"); }
  // Callback/factory access hands out the raw writable database/collection; deny outright.
  @Override public <T> T execute(org.springframework.data.mongodb.core.DbCallback<T> action) { throw denied("execute"); }
  @Override public <T> T execute(Class<?> entityClass, org.springframework.data.mongodb.core.CollectionCallback<T> action) { throw denied("execute"); }
  @Override public <T> T execute(String collectionName, org.springframework.data.mongodb.core.CollectionCallback<T> action) { throw denied("execute"); }
  @Override public org.springframework.data.mongodb.MongoDatabaseFactory getMongoDbFactory() { throw denied("getMongoDbFactory"); }
  @Override public org.springframework.data.mongodb.MongoDatabaseFactory getMongoDatabaseFactory() { throw denied("getMongoDatabaseFactory"); }
  @Override public <T> org.springframework.data.mongodb.core.ExecutableAggregationOperation.ExecutableAggregation<T> aggregateAndReturn(Class<T> type) { throw denied("aggregateAndReturn"); }

  // Aggregation reads pass, but $out/$merge stages write; reject those pipelines.
  private void checkAggregation(org.springframework.data.mongodb.core.aggregation.Aggregation aggregation) {
    if (aggregation != null && aggregation.getPipeline().isOutOrMerge())
      throw denied("aggregate:$out/$merge");
  }
  @Override public <O> org.springframework.data.mongodb.core.aggregation.AggregationResults<O> aggregate(org.springframework.data.mongodb.core.aggregation.TypedAggregation<?> aggregation, Class<O> outputType) { checkAggregation(aggregation); return super.aggregate(aggregation, outputType); }
  @Override public <O> org.springframework.data.mongodb.core.aggregation.AggregationResults<O> aggregate(org.springframework.data.mongodb.core.aggregation.TypedAggregation<?> aggregation, String collectionName, Class<O> outputType) { checkAggregation(aggregation); return super.aggregate(aggregation, collectionName, outputType); }
  @Override public <O> org.springframework.data.mongodb.core.aggregation.AggregationResults<O> aggregate(org.springframework.data.mongodb.core.aggregation.Aggregation aggregation, Class<?> inputType, Class<O> outputType) { checkAggregation(aggregation); return super.aggregate(aggregation, inputType, outputType); }
  @Override public <O> org.springframework.data.mongodb.core.aggregation.AggregationResults<O> aggregate(org.springframework.data.mongodb.core.aggregation.Aggregation aggregation, String collectionName, Class<O> outputType) { checkAggregation(aggregation); return super.aggregate(aggregation, collectionName, outputType); }
  @Override public <O> org.springframework.data.util.CloseableIterator<O> aggregateStream(org.springframework.data.mongodb.core.aggregation.TypedAggregation<?> aggregation, String collectionName, Class<O> outputType) { checkAggregation(aggregation); return super.aggregateStream(aggregation, collectionName, outputType); }
  @Override public <O> org.springframework.data.util.CloseableIterator<O> aggregateStream(org.springframework.data.mongodb.core.aggregation.TypedAggregation<?> aggregation, Class<O> outputType) { checkAggregation(aggregation); return super.aggregateStream(aggregation, outputType); }
  @Override public <O> org.springframework.data.util.CloseableIterator<O> aggregateStream(org.springframework.data.mongodb.core.aggregation.Aggregation aggregation, Class<?> inputType, Class<O> outputType) { checkAggregation(aggregation); return super.aggregateStream(aggregation, inputType, outputType); }
  @Override public <O> org.springframework.data.util.CloseableIterator<O> aggregateStream(org.springframework.data.mongodb.core.aggregation.Aggregation aggregation, String collectionName, Class<O> outputType) { checkAggregation(aggregation); return super.aggregateStream(aggregation, collectionName, outputType); }

  // ---- driver-level proxies ----
  private static final Set<String> COLLECTION_WRITES =
      Set.of(
          "insertOne", "insertMany", "updateOne", "updateMany", "replaceOne", "deleteOne",
          "deleteMany", "bulkWrite", "findOneAndUpdate", "findOneAndReplace", "findOneAndDelete",
          "createIndex", "createIndexes", "dropIndex", "dropIndexes", "drop", "renameCollection",
          "createSearchIndex", "createSearchIndexes", "updateSearchIndex", "dropSearchIndex");
  private static final Set<String> DATABASE_WRITES =
      Set.of("createCollection", "createView", "drop", "runCommand", "watch");

  @SuppressWarnings("unchecked")
  private MongoCollection<Document> readOnlyCollection(MongoCollection<Document> delegate) {
    InvocationHandler h =
        (proxy, method, args) -> {
          if (COLLECTION_WRITES.contains(method.getName())) throw denied(method.getName());
          if ("aggregate".equals(method.getName()) && args != null && args.length > 0
              && args[0] instanceof java.util.List) {
            for (Object stage : (java.util.List<?>) args[0]) {
              if (stage instanceof org.bson.conversions.Bson) {
                org.bson.BsonDocument doc = ((org.bson.conversions.Bson) stage).toBsonDocument(
                    org.bson.BsonDocument.class,
                    com.mongodb.MongoClientSettings.getDefaultCodecRegistry());
                if (doc.containsKey("$out") || doc.containsKey("$merge"))
                  throw denied("aggregate:$out/$merge");
              }
            }
          }
          // with* views must stay wrapped, otherwise they unwrap to a writable collection.
          Object result = invoke(delegate, method, args);
          if (result instanceof MongoCollection) return readOnlyCollection((MongoCollection<Document>) result);
          return result;
        };
    return (MongoCollection<Document>)
        Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class<?>[] {MongoCollection.class}, h);
  }

  private MongoDatabase readOnlyDatabase(MongoDatabase delegate) {
    InvocationHandler h =
        (proxy, method, args) -> {
          String name = method.getName();
          if ("runCommand".equals(name)) {
            // Only ping / connectionStatus style read commands.
            Object cmd = args != null && args.length > 0 ? args[0] : null;
            String key =
                cmd instanceof org.bson.conversions.Bson
                    ? ((org.bson.conversions.Bson) cmd)
                        .toBsonDocument(Document.class, com.mongodb.MongoClientSettings.getDefaultCodecRegistry())
                        .keySet().stream().findFirst().orElse("")
                    : "";
            if (!Set.of("ping", "connectionStatus", "hello", "isMaster", "buildInfo").contains(key))
              throw denied("runCommand:" + key);
          } else if (DATABASE_WRITES.contains(name)) {
            throw denied(name);
          }
          Object result = invoke(delegate, method, args);
          if (result instanceof MongoCollection)
            return readOnlyCollection((MongoCollection<Document>) result);
          if (result instanceof MongoDatabase) return readOnlyDatabase((MongoDatabase) result);
          return result;
        };
    return (MongoDatabase)
        Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {MongoDatabase.class}, h);
  }

  private static Object invoke(Object delegate, Method method, Object[] args) throws Throwable {
    try {
      return method.invoke(delegate, args);
    } catch (InvocationTargetException e) {
      throw e.getCause();
    }
  }
}
